// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1

export type AiDictationFailure = 'not-allowed' | 'audio-capture' | 'busy' | 'network' | 'no-credits' | 'disabled' | 'dismissed' | 'error';

export interface AiDictationHandlers {
  ready(): void;
  words(text: string, final: boolean): void;
  ended(reason: string): void;
  failed(failure: AiDictationFailure, message?: string): void;
}

export interface AiDictationLevels {
  level: number;
  bands: [number, number, number];
}

export interface AiDictationOptions {
  url: string;
  token: string;
  language: string;
  deviceId?: string | null;
}

const SAMPLE_RATE = 16000;
const CHUNK_SAMPLES = SAMPLE_RATE / 10;
const STOP_WAIT_MS = 6000;

const WORKLET = `
class TbPcmCapture extends AudioWorkletProcessor {
  constructor() {
    super();
    this.ratio = sampleRate / ${SAMPLE_RATE};
    this.at = 0;
    this.out = new Int16Array(${CHUNK_SAMPLES});
    this.n = 0;
  }
  process(inputs) {
    const input = inputs[0] && inputs[0][0];
    if (!input) {
      return true;
    }
    while (this.at < input.length) {
      const i = Math.floor(this.at);
      const f = this.at - i;
      const a = input[i];
      const b = i + 1 < input.length ? input[i + 1] : a;
      const s = Math.max(-1, Math.min(1, a + (b - a) * f));
      this.out[this.n++] = s < 0 ? s * 0x8000 : s * 0x7fff;
      if (this.n === this.out.length) {
        this.port.postMessage(this.out.buffer, [this.out.buffer]);
        this.out = new Int16Array(${CHUNK_SAMPLES});
        this.n = 0;
      }
      this.at += this.ratio;
    }
    this.at -= input.length;
    return true;
  }
}
registerProcessor('tb-pcm-capture', TbPcmCapture);
`;

let workletUrl: string | null = null;

const workletModule = (): string => {
  if (!workletUrl) {
    workletUrl = URL.createObjectURL(new Blob([WORKLET], {type: 'application/javascript'}));
  }
  return workletUrl;
};

export const aiMicFailure = (error: unknown): AiDictationFailure => {
  const name = (error as DOMException)?.name;
  const message = (error as DOMException)?.message ?? '';
  if (name === 'NotAllowedError' || name === 'SecurityError') {
    return /dismiss/i.test(message) ? 'dismissed' : 'not-allowed';
  }
  if (name === 'NotFoundError' || name === 'OverconstrainedError') {
    return 'audio-capture';
  }
  if (name === 'NotReadableError' || name === 'AbortError') {
    return 'busy';
  }
  return 'error';
};

export const aiMicConstraints = (deviceId?: string | null): MediaStreamConstraints => ({
  audio: {
    ...(deviceId ? {deviceId: {ideal: deviceId}} : {}),
    channelCount: 1,
    echoCancellation: true,
    noiseSuppression: true,
    autoGainControl: true
  }
});

export class AiDictationMeter {

  private context: AudioContext;
  private analyser: AnalyserNode;
  private freq: Uint8Array<ArrayBuffer>;
  private wave: Uint8Array<ArrayBuffer>;

  constructor(context: AudioContext, source: AudioNode) {
    this.context = context;
    this.analyser = context.createAnalyser();
    this.analyser.fftSize = 512;
    this.analyser.smoothingTimeConstant = 0.5;
    this.freq = new Uint8Array(this.analyser.frequencyBinCount);
    this.wave = new Uint8Array(this.analyser.fftSize);
    source.connect(this.analyser);
  }

  read(): AiDictationLevels {
    this.analyser.getByteFrequencyData(this.freq);
    this.analyser.getByteTimeDomainData(this.wave);
    let sum = 0;
    for (const v of this.wave) {
      const x = (v - 128) / 128;
      sum += x * x;
    }
    const level = Math.min(1, Math.sqrt(sum / this.wave.length) * 4);
    const hz = this.context.sampleRate / this.analyser.fftSize;
    const band = (from: number, to: number) => {
      const a = Math.max(1, Math.floor(from / hz));
      const b = Math.min(this.freq.length - 1, Math.ceil(to / hz));
      let peak = 0;
      for (let i = a; i <= b; i++) {
        peak = Math.max(peak, this.freq[i]);
      }
      return Math.max(0, Math.min(1, (peak - 90) / 140));
    };
    return {level, bands: [band(80, 500), band(500, 2000), band(2000, 6000)]};
  }

}

export class AiDictationRun {

  private socket: WebSocket | null = null;
  private stream: MediaStream | null = null;
  private context: AudioContext | null = null;
  private worklet: AudioWorkletNode | null = null;
  private meter: AiDictationMeter | null = null;
  private queued: ArrayBuffer[] = [];
  private micOpen = false;
  private serverReady = false;
  private announced = false;
  private stopping = false;
  private over = false;
  private stopTimer: ReturnType<typeof setTimeout> | undefined;
  private words = '';

  deviceLabel = '';

  constructor(private options: AiDictationOptions, private handlers: AiDictationHandlers) {
  }

  start(): void {
    try {
      this.context = new AudioContext();
      this.context.resume().catch(() => {});
    } catch {
      this.context = null;
    }
    queueMicrotask(() => {
      if (!this.over) {
        this.openSocket();
        this.openMic();
      }
    });
  }

  levels(): AiDictationLevels | null {
    return this.meter?.read() ?? null;
  }

  get heardAnything(): boolean {
    return !!this.words.trim();
  }

  stop(): void {
    if (this.over || this.stopping) {
      return;
    }
    this.stopping = true;
    this.releaseMic();
    if (!this.serverReady && !this.socketOpen()) {
      this.finish('stopped');
      return;
    }
    this.sendText({type: 'stop'});
    this.stopTimer = setTimeout(() => this.finish('stopped'), STOP_WAIT_MS);
  }

  abort(): void {
    if (this.over) {
      return;
    }
    this.over = true;
    clearTimeout(this.stopTimer);
    this.releaseMic();
    if (this.socketOpen()) {
      this.sendText({type: 'cancel'});
    }
    this.closeSocket();
  }

  private openSocket(): void {
    let socket: WebSocket;
    try {
      socket = new WebSocket(this.options.url);
    } catch {
      this.fail('network');
      return;
    }
    socket.binaryType = 'arraybuffer';
    this.socket = socket;
    socket.onopen = () => {
      if (this.over) {
        return;
      }
      socket.send(JSON.stringify({type: 'auth', token: this.options.token}));
      socket.send(JSON.stringify({type: 'start', language: this.options.language}));
      this.queued.forEach(chunk => socket.send(chunk));
      this.queued = [];
    };
    socket.onmessage = event => this.onEvent(event.data);
    socket.onerror = () => this.fail('network');
    socket.onclose = () => {
      if (!this.over) {
        if (this.stopping) {
          this.finish('stopped');
        } else {
          this.fail('network');
        }
      }
    };
  }

  private async openMic(): Promise<void> {
    if (!navigator.mediaDevices?.getUserMedia) {
      this.fail('audio-capture');
      return;
    }
    let stream: MediaStream;
    try {
      stream = await navigator.mediaDevices.getUserMedia(aiMicConstraints(this.options.deviceId));
    } catch (error) {
      this.fail(aiMicFailure(error));
      return;
    }
    if (this.over || this.stopping) {
      stream.getTracks().forEach(track => track.stop());
      return;
    }
    this.stream = stream;
    this.deviceLabel = stream.getAudioTracks()[0]?.label ?? '';
    try {
      const context = this.context ?? new AudioContext();
      this.context = context;
      await context.audioWorklet.addModule(workletModule());
      if (this.over || this.stopping) {
        this.releaseMic();
        return;
      }
      const source = context.createMediaStreamSource(stream);
      const worklet = new AudioWorkletNode(context, 'tb-pcm-capture', {numberOfInputs: 1, numberOfOutputs: 0, channelCount: 1});
      worklet.port.onmessage = event => this.onChunk(event.data as ArrayBuffer);
      source.connect(worklet);
      this.worklet = worklet;
      this.meter = new AiDictationMeter(context, source);
      if (context.state === 'suspended') {
        await context.resume();
      }
    } catch {
      this.fail('error');
      return;
    }
    this.micOpen = true;
    this.announceReady();
  }

  private onChunk(chunk: ArrayBuffer): void {
    if (this.over || this.stopping) {
      return;
    }
    if (this.socket?.readyState === WebSocket.OPEN) {
      this.socket.send(chunk);
    } else if (this.queued.length < 50) {
      this.queued.push(chunk);
    }
  }

  private onEvent(data: unknown): void {
    if (this.over || typeof data !== 'string') {
      return;
    }
    let event: {type?: string; text?: string; code?: string; message?: string; reason?: string};
    try {
      event = JSON.parse(data);
    } catch {
      return;
    }
    switch (event.type) {
      case 'ready':
        this.serverReady = true;
        this.announceReady();
        break;
      case 'interim':
      case 'final':
        this.words = event.text ?? '';
        this.handlers.words(this.words, event.type === 'final');
        break;
      case 'ended':
        this.finish(event.reason ?? 'stopped');
        break;
      case 'error':
        this.fail(event.code === 'NO_CREDITS' ? 'no-credits' : event.code === 'DISABLED' ? 'disabled'
          : event.code === 'UNAVAILABLE' ? 'network' : 'error', event.message);
        break;
    }
  }

  private announceReady(): void {
    if (!this.announced && this.micOpen && this.serverReady && !this.over) {
      this.announced = true;
      this.handlers.ready();
    }
  }

  private finish(reason: string): void {
    if (this.over) {
      return;
    }
    this.over = true;
    clearTimeout(this.stopTimer);
    this.releaseMic();
    this.closeSocket();
    this.handlers.ended(reason);
  }

  private fail(failure: AiDictationFailure, message?: string): void {
    if (this.over) {
      return;
    }
    if (this.stopping && failure === 'network') {
      this.finish('stopped');
      return;
    }
    this.over = true;
    clearTimeout(this.stopTimer);
    this.releaseMic();
    this.closeSocket();
    this.handlers.failed(failure, message);
  }

  private releaseMic(): void {
    this.micOpen = false;
    this.worklet?.port.close();
    this.worklet?.disconnect();
    this.worklet = null;
    this.meter = null;
    this.stream?.getTracks().forEach(track => track.stop());
    this.stream = null;
    this.context?.close().catch(() => {});
    this.context = null;
    this.queued = [];
  }

  private socketOpen(): boolean {
    return this.socket?.readyState === WebSocket.OPEN || this.socket?.readyState === WebSocket.CONNECTING;
  }

  private sendText(message: object): void {
    if (this.socket?.readyState === WebSocket.OPEN) {
      this.socket.send(JSON.stringify(message));
    } else if (this.socket?.readyState === WebSocket.CONNECTING) {
      this.socket.addEventListener('open', () => this.socket?.send(JSON.stringify(message)), {once: true});
    }
  }

  private closeSocket(): void {
    const socket = this.socket;
    this.socket = null;
    if (socket) {
      socket.onopen = socket.onmessage = socket.onerror = socket.onclose = null;
      if (socket.readyState === WebSocket.OPEN || socket.readyState === WebSocket.CONNECTING) {
        socket.close();
      }
    }
  }

}
