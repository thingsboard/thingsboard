// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1

export type AiDictationFailure = 'not-allowed' | 'audio-capture' | 'busy' | 'network' | 'no-credits' | 'unauthorized' | 'running'
  | 'disabled' | 'dismissed' | 'error';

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
  token: () => Promise<string>;
  language: string;
  deviceId?: string | null;
}

const SAMPLE_RATE = 16000;
const CHUNK_SAMPLES = SAMPLE_RATE / 10;
const STOP_WAIT_MS = 6000;

const SERVER_FAILURES: Record<string, AiDictationFailure> = {
  NO_CREDITS: 'no-credits',
  DISABLED: 'disabled',
  UNAVAILABLE: 'network',
  UNAUTHORIZED: 'unauthorized',
  BUSY: 'running'
};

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

export const aiFollower = () => {
  let value = 0;
  let at = 0;
  return (x: number): number => {
    const now = performance.now();
    const k = 1 - Math.pow(1 - (x > value ? 0.5 : 0.12), Math.min(6, at ? (now - at) / 16.7 : 1));
    at = now;
    value += (x - value) * k;
    return value;
  };
};

export class AiMicInput {

  readonly label: string;

  private constructor(readonly context: AudioContext, readonly source: MediaStreamAudioSourceNode,
                      private stream: MediaStream, private meter: AiDictationMeter) {
    this.label = stream.getAudioTracks()[0]?.label ?? '';
  }

  static async open(deviceId?: string | null, context?: AudioContext | null): Promise<AiMicInput> {
    const stream = await navigator.mediaDevices.getUserMedia(aiMicConstraints(deviceId));
    try {
      const audio = context ?? new AudioContext();
      const source = audio.createMediaStreamSource(stream);
      const input = new AiMicInput(audio, source, stream, new AiDictationMeter(audio, source));
      if (audio.state === 'suspended') {
        await audio.resume();
      }
      return input;
    } catch (error) {
      stream.getTracks().forEach(track => track.stop());
      throw error;
    }
  }

  levels(): AiDictationLevels {
    return this.meter.read();
  }

  close(): void {
    this.stream.getTracks().forEach(track => track.stop());
    this.context.close().catch(() => {});
  }

}

export class AiDictationRun {

  private socket: WebSocket | null = null;
  private input: AiMicInput | null = null;
  private context: AudioContext | null = null;
  private worklet: AudioWorkletNode | null = null;
  private queued: ArrayBuffer[] = [];
  private pending: string[] = [];
  private micOpen = false;
  private serverReady = false;
  private authed = false;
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
    return this.input?.levels() ?? null;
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
    if (!this.over && this.authed && this.socket?.readyState === WebSocket.OPEN) {
      this.socket.send(JSON.stringify({type: 'cancel'}));
    }
    this.teardown();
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
    const token = this.options.token();
    token.catch(() => this.fail('unauthorized'));
    socket.onopen = () => token.then(value => {
      if (this.over || this.socket !== socket) {
        return;
      }
      socket.send(JSON.stringify({type: 'auth', token: value}));
      socket.send(JSON.stringify({type: 'start', language: this.options.language}));
      this.authed = true;
      this.queued.forEach(chunk => socket.send(chunk));
      this.queued = [];
      this.pending.forEach(message => socket.send(message));
      this.pending = [];
    }, () => undefined);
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
    let input: AiMicInput;
    try {
      input = await AiMicInput.open(this.options.deviceId, this.context);
    } catch (error) {
      this.fail(aiMicFailure(error));
      return;
    }
    if (this.over || this.stopping) {
      input.close();
      return;
    }
    this.input = input;
    this.context = input.context;
    this.deviceLabel = input.label;
    try {
      await input.context.audioWorklet.addModule(workletModule());
      if (this.over || this.stopping) {
        this.releaseMic();
        return;
      }
      const worklet = new AudioWorkletNode(input.context, 'tb-pcm-capture', {numberOfInputs: 1, numberOfOutputs: 0, channelCount: 1});
      worklet.port.onmessage = event => this.onChunk(event.data as ArrayBuffer);
      input.source.connect(worklet);
      this.worklet = worklet;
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
    if (this.authed && this.socket?.readyState === WebSocket.OPEN) {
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
        this.fail(SERVER_FAILURES[event.code] ?? 'error', event.message);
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
    if (this.teardown()) {
      this.handlers.ended(reason);
    }
  }

  private fail(failure: AiDictationFailure, message?: string): void {
    if (this.stopping && failure === 'network') {
      this.finish('stopped');
    } else if (this.teardown()) {
      this.handlers.failed(failure, message);
    }
  }

  private teardown(): boolean {
    if (this.over) {
      return false;
    }
    this.over = true;
    clearTimeout(this.stopTimer);
    this.releaseMic();
    this.closeSocket();
    return true;
  }

  private releaseMic(): void {
    this.micOpen = false;
    this.worklet?.port.close();
    this.worklet?.disconnect();
    this.worklet = null;
    if (this.input) {
      this.input.close();
    } else {
      this.context?.close().catch(() => {});
    }
    this.input = null;
    this.context = null;
    this.queued = [];
  }

  private socketOpen(): boolean {
    return this.socket?.readyState === WebSocket.OPEN || this.socket?.readyState === WebSocket.CONNECTING;
  }

  private sendText(message: object): void {
    if (this.authed && this.socket?.readyState === WebSocket.OPEN) {
      this.socket.send(JSON.stringify(message));
    } else if (this.socketOpen()) {
      this.pending.push(JSON.stringify(message));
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
