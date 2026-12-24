// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { computed, inject, Injectable, NgZone, OnDestroy, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { take } from 'rxjs/operators';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { readStored, writeStored } from '@core/local-storage/stored';
import { AI_DICTATION_MOD, AiDictationService } from '@core/services/ai-dictation.service';
import { aiFollower, AiDictationFailure, AiDictationRun } from '@core/services/ai-dictation-run';
import { aiToast } from '@home/components/ai/ai-toast.models';

export type AiMicState = 'idle' | 'wait' | 'on' | 'quiet' | 'blocked';

export interface AiMicDevice {
  deviceId: string;
  label: string;
}

export interface AiDictationHost {
  field(): HTMLTextAreaElement | undefined;
  area(): HTMLElement | undefined;
  composer(): HTMLElement | undefined;
  eqCells(): HTMLElement[];
  mirror(): HTMLElement | undefined;
  hasFocus(): boolean;
  written(value: string): void;
  resize(): void;
  toastTarget(): string | undefined;
}

interface DictationBase {
  before: string;
  after: string;
  orig: string;
}

const QUIET_MS = 10000;
const HOLD_MS = 400;
const HOLD_LIVE_MS = 2500;
const HIDDEN_STOP_MS = 1000;
const SAID_MS = 450;
const EQ_STEP_MS = 80;
const MIC_KEY = 'tb-ai-microphone';

const MIC_WHY: Partial<Record<AiDictationFailure, string>> = {
  'not-allowed': 'ai-assistant.dictation.why-not-allowed',
  'audio-capture': 'ai-assistant.dictation.why-no-microphone',
  'busy': 'ai-assistant.dictation.why-busy',
  'network': 'ai-assistant.dictation.why-network',
  'no-credits': 'ai-assistant.dictation.why-no-credits',
  'unauthorized': 'ai-assistant.dictation.why-signed-out',
  'running': 'ai-assistant.dictation.why-running'
};

@Injectable()
export class AiComposerDictation implements OnDestroy {

  private service = inject(AiDictationService);
  private translate = inject(TranslateService);
  private store = inject<Store<AppState>>(Store);
  private zone = inject(NgZone);

  readonly key = [AI_DICTATION_MOD, 'Shift', 'Space'];
  readonly enabled = this.service.enabled;
  readonly state = signal<AiMicState>('idle');
  readonly held = signal(false);
  readonly why = signal('');
  readonly live = signal('');
  readonly deviceName = signal('');
  readonly hears = signal(false);
  readonly saying = signal(false);
  readonly listening = computed(() => this.state() === 'on' || this.state() === 'wait');

  deviceId: string | null = readStored(MIC_KEY);

  private host: AiDictationHost | null = null;
  private run: AiDictationRun | null = null;
  private pendingRun: AiDictationRun | null = null;
  private base: DictationBase | null = null;
  private placed = '';
  private caret = 0;
  private committing = false;
  private quietTimer: ReturnType<typeof setTimeout> | undefined;
  private heldTimer: ReturnType<typeof setTimeout> | undefined;
  private hiddenTimer: ReturnType<typeof setTimeout> | undefined;
  private pressAt = 0;
  private pressed = false;
  private clickFromPress = false;
  private pressTouch = false;
  private lastStop = 0;
  private frame = 0;
  private saidRuns: Array<{a: number; b: number; t: number}> = [];
  private unwatchBack: (() => void) | null = null;
  private removeComposer: (() => void) | null = null;
  private readonly handle = {stop: () => this.stop()};
  private readonly onVisibility = () => {
    clearTimeout(this.hiddenTimer);
    if (document.hidden && this.listening()) {
      this.hiddenTimer = setTimeout(() => {
        if (document.hidden && this.listening()) {
          this.stop();
        }
      }, HIDDEN_STOP_MS);
    }
  };
  private readonly onSelection = () => this.caretMoved();

  attach(host: AiDictationHost): void {
    this.host = host;
    this.service.getInfo().pipe(take(1)).subscribe();
    this.removeComposer = this.service.addComposer({
      element: () => host.area(),
      hasFocus: () => host.hasFocus(),
      toggle: () => this.toggle()
    });
    document.addEventListener('visibilitychange', this.onVisibility);
  }

  ngOnDestroy(): void {
    this.removeComposer?.();
    document.removeEventListener('visibilitychange', this.onVisibility);
    document.removeEventListener('selectionchange', this.onSelection);
    clearTimeout(this.hiddenTimer);
    clearTimeout(this.heldTimer);
    this.unwatchBack?.();
    this.abort();
    this.host = null;
  }

  get stoppedAt(): number {
    return this.lastStop;
  }

  placeholder(): string | null {
    switch (this.state()) {
      case 'wait':
        return this.translate.instant('ai-assistant.dictation.waiting-placeholder');
      case 'on':
        return this.translate.instant(this.held() ? 'ai-assistant.dictation.held-placeholder' : 'ai-assistant.dictation.listening-placeholder');
      case 'quiet':
        return this.translate.instant('ai-assistant.dictation.nothing-heard');
      default:
        return null;
    }
  }

  liveLevel(): (() => number) | null {
    return this.listening() ? () => this.run?.levels()?.level ?? 0 : null;
  }

  toggle(): void {
    if (this.listening()) {
      this.stop();
    } else {
      this.start();
    }
  }

  clearQuiet(): void {
    if (this.state() === 'quiet') {
      this.state.set('idle');
    }
  }

  edited(): void {
    const field = this.host?.field();
    if (!this.committing && this.listening() && this.base && field?.value !== this.placed) {
      this.abort();
    } else {
      this.clearQuiet();
    }
  }

  onMicClick(event: MouseEvent): void {
    event.stopPropagation();
    if (this.clickFromPress) {
      this.clickFromPress = false;
      return;
    }
    if (!this.pressed) {
      this.toggle();
    }
  }

  onMicKeydown(event: KeyboardEvent): void {
    if (event.key === 'Escape' && this.listening()) {
      event.preventDefault();
      event.stopPropagation();
      this.stop();
    }
  }

  onMicTouchStart(event: TouchEvent): void {
    if (event.cancelable) {
      event.preventDefault();
    }
  }

  onMicPointerDown(event: PointerEvent): void {
    this.clickFromPress = false;
    const touch = event.pointerType === 'touch';
    if (touch && this.listening()) {
      this.stop();
      return;
    }
    if (event.button !== 0 || event.ctrlKey || this.listening()) {
      return;
    }
    this.clickFromPress = true;
    this.pressed = true;
    this.pressAt = performance.now();
    this.pressTouch = touch;
    this.start(!touch);
    this.capturePointer(event);
    clearTimeout(this.heldTimer);
    this.heldTimer = setTimeout(() => this.holdIfLive(), HOLD_MS);
  }

  onMicPointerUp(event?: PointerEvent): void {
    if (!(event?.pointerType === 'touch' && this.pressTouch)) {
      this.releasePress();
    }
  }

  onMicPointerCancel(event?: PointerEvent): void {
    if (!(event?.pointerType === 'touch' && this.pressTouch)) {
      this.cancelPress();
    }
  }

  onMicTouchEnd(): void {
    if (this.pressTouch) {
      this.releasePress();
    }
  }

  onMicTouchCancel(): void {
    if (this.pressTouch) {
      this.cancelPress();
    }
  }

  pickDevice(device: AiMicDevice): void {
    const was = this.deviceId;
    this.deviceId = device.deviceId || null;
    this.deviceName.set(device.label);
    writeStored(MIC_KEY, this.deviceId);
    if (this.listening() && was !== this.deviceId) {
      const {base, placed} = this;
      this.run?.abort();
      this.run = null;
      this.base = base;
      this.placed = placed;
      this.openRun();
    }
    const name = device.label || this.translate.instant('ai-assistant.dictation.default-microphone');
    this.live.set(this.translate.instant('ai-assistant.dictation.microphone-is', {name}));
  }

  stop(): void {
    if (!this.listening()) {
      return;
    }
    clearTimeout(this.quietTimer);
    this.lastStop = performance.now();
    const run = this.run;
    this.run = null;
    this.quit();
    if (run) {
      this.pendingRun = run;
      run.stop();
    } else {
      this.commit();
    }
  }

  abort(): void {
    if (!this.listening() && !this.pendingRun) {
      return;
    }
    clearTimeout(this.quietTimer);
    this.run?.abort();
    this.pendingRun?.abort();
    this.run = null;
    this.pendingRun = null;
    this.base = null;
    this.clearSaid();
    if (this.listening()) {
      this.quit();
    }
  }

  clearSaid(): void {
    this.saying.set(false);
    this.host?.mirror()?.replaceChildren();
    this.saidRuns = [];
  }

  placeMirror(): void {
    const mirror = this.host?.mirror();
    const field = this.host?.field();
    if (!mirror || !field || !this.saying()) {
      return;
    }
    const style = getComputedStyle(field);
    Object.assign(mirror.style, {
      left: field.offsetLeft + 'px',
      top: field.offsetTop + 'px',
      width: field.clientWidth + 'px',
      height: field.clientHeight + 'px',
      padding: style.padding,
      fontFamily: style.fontFamily,
      fontSize: style.fontSize,
      fontWeight: style.fontWeight,
      lineHeight: style.lineHeight,
      letterSpacing: style.letterSpacing
    });
    mirror.scrollTop = field.scrollTop;
  }

  syncMirrorScroll(): void {
    const mirror = this.host?.mirror();
    const field = this.host?.field();
    if (mirror && field) {
      mirror.scrollTop = field.scrollTop;
    }
  }

  caretMoved(): void {
    const field = this.host?.field();
    if (!this.listening() || !field || document.activeElement !== field || !this.base || field.value !== this.placed) {
      return;
    }
    if (field.selectionStart !== this.caret || field.selectionEnd !== this.caret) {
      this.settle();
    }
  }

  private start(focusField = true): void {
    const field = this.host?.field();
    if (!field || !this.enabled() || this.listening()) {
      return;
    }
    if (this.pendingRun) {
      this.pendingRun.abort();
      this.pendingRun = null;
      this.commit();
    }
    this.unwatchBack?.();
    this.service.claim(this.handle);
    const a = field.selectionStart ?? field.value.length;
    const b = field.selectionEnd ?? a;
    this.base = {before: field.value.slice(0, a), after: field.value.slice(b), orig: field.value};
    this.placed = field.value;
    const focused = this.host.hasFocus();
    if (!focused && focusField) {
      field.focus({preventScroll: true});
    }
    this.caret = this.base.before.length;
    if (focused || focusField) {
      field.selectionStart = field.selectionEnd = this.caret;
    }
    this.state.set('wait');
    this.live.set(this.translate.instant('ai-assistant.dictation.waiting'));
    document.addEventListener('selectionchange', this.onSelection);
    this.openRun();
    this.loop();
  }

  private openRun(): void {
    const run = this.service.open({
      ready: () => {
        if (this.run !== run) {
          return;
        }
        this.state.set('on');
        this.holdIfLive();
        if (run.deviceLabel) {
          this.deviceName.set(run.deviceLabel);
        }
        this.live.set(this.translate.instant('ai-assistant.dictation.listening'));
        this.armQuiet();
      },
      words: (text, final) => {
        if (this.run === run || (this.run === null && this.base)) {
          this.heard(final ? text : text.replace(/([.!?])(?=[A-Z])/g, '$1 '));
        }
      },
      ended: reason => {
        if (this.run === run || this.run === null) {
          this.finish(run.heardAnything, reason);
        }
      },
      failed: failure => {
        if (this.run === run || this.run === null) {
          this.failed(failure);
        }
      }
    }, this.deviceId);
    this.run = run;
  }

  private quit(): void {
    if (!this.base) {
      this.clearSaid();
    }
    document.removeEventListener('selectionchange', this.onSelection);
    this.state.set('idle');
    this.held.set(false);
    this.hears.set(false);
    this.service.release(this.handle);
    cancelAnimationFrame(this.frame);
    this.host?.composer()?.style.setProperty('--lvl', '0');
    this.live.set(this.translate.instant('ai-assistant.dictation.stopped'));
  }

  private settle(): void {
    const base = this.base;
    this.abort();
    this.base = base;
    this.commit();
  }

  private finish(heardAnything: boolean, reason: string): void {
    this.pendingRun = null;
    const nothing = !heardAnything && !!this.base && this.placed === this.base.orig;
    if (this.listening()) {
      this.quit();
    }
    this.commit();
    if (reason === 'silence' || (nothing && reason === 'idle')) {
      this.nothingHeard();
    }
  }

  private failed(failure: AiDictationFailure): void {
    this.run = null;
    this.settle();
    if (failure === 'dismissed') {
      return;
    }
    if (failure === 'disabled') {
      this.service.turnedOff();
      return;
    }
    const why = this.translate.instant(MIC_WHY[failure] ?? 'ai-assistant.dictation.why-stopped');
    if (failure === 'not-allowed' || failure === 'audio-capture') {
      this.state.set('blocked');
      this.why.set(why);
      this.watchBack(failure);
    }
    this.live.set(why);
    this.store.dispatch(new ActionNotificationShow(aiToast(why, 'error', this.host?.toastTarget())));
  }

  private nothingHeard(): void {
    this.state.set('quiet');
    this.live.set(this.translate.instant('ai-assistant.dictation.nothing-heard'));
  }

  private watchBack(failure: AiDictationFailure): void {
    this.unwatchBack?.();
    const back = (said: string) => {
      this.unwatchBack?.();
      if (this.state() === 'blocked') {
        this.state.set('idle');
        this.live.set(this.translate.instant(said));
      }
    };
    const media = navigator.mediaDevices;
    if (failure === 'audio-capture' && media?.addEventListener) {
      const changed = () => media.enumerateDevices().then(list => {
        if (list.some(device => device.kind === 'audioinput')) {
          back('ai-assistant.dictation.microphone-connected');
        }
      });
      media.addEventListener('devicechange', changed);
      this.unwatchBack = () => {
        media.removeEventListener('devicechange', changed);
        this.unwatchBack = null;
      };
      return;
    }
    let status: PermissionStatus | null = null;
    let gone = false;
    this.unwatchBack = () => {
      gone = true;
      if (status) {
        status.onchange = null;
      }
      this.unwatchBack = null;
    };
    navigator.permissions?.query({name: 'microphone' as PermissionName}).then(current => {
      if (gone) {
        return;
      }
      status = current;
      current.onchange = () => {
        if (current.state !== 'denied') {
          back('ai-assistant.dictation.microphone-allowed');
        }
      };
    }).catch(() => {});
  }

  private capturePointer(event: PointerEvent): void {
    try {
      (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
    } catch {
      return;
    }
  }

  private releasePress(): void {
    if (!this.pressed) {
      return;
    }
    clearTimeout(this.heldTimer);
    const held = this.held();
    this.held.set(false);
    if (held && this.state() === 'on') {
      this.stop();
    } else if (held) {
      this.armQuiet();
    }
    setTimeout(() => this.pressed = false);
  }

  private cancelPress(): void {
    if (!this.pressed) {
      return;
    }
    clearTimeout(this.heldTimer);
    this.pressed = false;
    if (this.held()) {
      this.held.set(false);
      this.armQuiet();
    }
  }

  private holdIfLive(): void {
    const elapsed = performance.now() - this.pressAt;
    if (this.pressed && this.state() === 'on' && elapsed >= HOLD_MS && elapsed <= HOLD_LIVE_MS) {
      this.held.set(true);
      clearTimeout(this.quietTimer);
    }
  }

  private armQuiet(): void {
    clearTimeout(this.quietTimer);
    if (this.state() !== 'on' || this.held()) {
      return;
    }
    this.quietTimer = setTimeout(() => {
      if (this.state() !== 'on') {
        return;
      }
      if (!this.run?.heardAnything && this.base && this.placed === this.base.orig) {
        this.settle();
        this.nothingHeard();
      } else {
        this.stop();
      }
    }, QUIET_MS);
  }

  private heard(text: string): void {
    const field = this.host?.field();
    if (!field || !this.base || field.value !== this.placed) {
      return;
    }
    if (this.listening() && document.activeElement === field && (field.selectionStart !== this.caret || field.selectionEnd !== this.caret)) {
      this.caretMoved();
      return;
    }
    let said = text.replace(/[ \t]+/g, ' ').replace(/ *\n */g, '\n').trim();
    if (!said) {
      return;
    }
    const {before, after} = this.base;
    if (!before.trim() || /[.!?]\s*$/.test(before)) {
      said = said[0].toUpperCase() + said.slice(1);
    }
    const lead = before && !/\s$/.test(before) ? ' ' : '';
    const tail = after && !/^\s/.test(after) ? ' ' : '';
    const next = before + lead + said + tail + after;
    if (next === field.value) {
      return;
    }
    const prev = field.value;
    const end = (before + lead + said).length;
    let from = 0;
    while (from < end && prev[from] === next[from]) {
      from++;
    }
    if (from < end && !/\s/.test(next[from])) {
      while (from > before.length && !/\s/.test(next[from - 1])) {
        from--;
      }
    }
    field.value = this.placed = next;
    this.host.written(next);
    if (document.activeElement === field) {
      field.selectionStart = field.selectionEnd = end;
    }
    this.caret = end;
    if (!after) {
      field.scrollTop = field.scrollHeight;
    }
    this.host.resize();
    this.drawSaid(from, end);
    this.armQuiet();
  }

  private commit(): void {
    const field = this.host?.field();
    const base = this.base;
    this.base = null;
    if (!field || !base || field.value !== this.placed || !this.host.hasFocus()) {
      this.clearSaid();
      return;
    }
    const inField = document.activeElement === field;
    const s0 = field.selectionStart;
    const s1 = field.selectionEnd;
    const moved = inField && (s0 !== this.caret || s1 !== this.caret);
    const from = base.before.length;
    const to = base.orig.length - base.after.length;
    if (this.placed === base.orig) {
      if (inField && !moved) {
        field.selectionStart = from;
        field.selectionEnd = to;
      }
      this.clearSaid();
      return;
    }
    const words = this.placed.slice(from, this.placed.length - base.after.length);
    const back = document.activeElement as HTMLElement;
    this.committing = true;
    field.value = base.orig;
    field.selectionStart = from;
    field.selectionEnd = to;
    if (back !== field) {
      field.focus({preventScroll: true});
    }
    let ok = false;
    try {
      ok = document.execCommand('insertText', false, words);
    } catch {
      ok = false;
    }
    if (!ok || field.value !== this.placed) {
      field.value = this.placed;
    }
    this.committing = false;
    this.host.written(field.value);
    field.selectionStart = moved ? s0 : this.caret;
    field.selectionEnd = moved ? s1 : this.caret;
    if (back && back !== field && back !== document.body && back.isConnected) {
      back.focus({preventScroll: true});
    }
    this.clearSaid();
    this.host.resize();
  }

  private loop(): void {
    cancelAnimationFrame(this.frame);
    const composer = this.host?.composer();
    const cells = this.host?.eqCells() ?? [];
    const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
    const level = aiFollower();
    const bands = [aiFollower(), aiFollower(), aiFollower()];
    let hears = false;
    let peaks = [0, 0, 0];
    let eqAt = 0;
    const draw = (lit: number[]) => lit.forEach((count, column) => {
      for (let row = 0; row < 3; row++) {
        cells[column + (2 - row) * 3]?.classList.toggle('on', row < count);
      }
    });
    draw([1, 1, 1]);
    this.hears.set(false);
    composer?.style.setProperty('--lvl', '0');
    const tick = () => {
      if (!this.listening()) {
        return;
      }
      const levels = this.run?.levels();
      if (levels) {
        const e = level(levels.level);
        const now = e > (hears ? 0.07 : 0.12);
        if (now !== hears) {
          hears = now;
          this.zone.run(() => this.hears.set(now));
        }
        composer?.style.setProperty('--lvl', (calm ? 0.5 : e).toFixed(3));
        const shaped = calm ? [0.4, 0.5, 0.3] : levels.bands.map((band, i) => bands[i](band));
        peaks = peaks.map((peak, i) => Math.max(peak, shaped[i]));
        const at = performance.now();
        if (at - eqAt >= EQ_STEP_MS) {
          eqAt = at;
          draw(peaks.map(x => x < 0.3 ? 1 : x < 0.55 ? 2 : 3));
          peaks = [0, 0, 0];
        }
      }
      this.frame = requestAnimationFrame(tick);
    };
    this.zone.runOutsideAngular(() => this.frame = requestAnimationFrame(tick));
  }

  private drawSaid(from: number, to: number): void {
    const mirror = this.host?.mirror();
    const field = this.host?.field();
    if (!mirror || !field || matchMedia('(prefers-reduced-motion: reduce)').matches) {
      return;
    }
    const now = performance.now();
    const value = field.value;
    this.saidRuns = this.saidRuns.filter(run => now - run.t < SAID_MS && run.b <= from);
    if (to > from) {
      this.saidRuns.push({a: from, b: to, t: now});
    }
    mirror.replaceChildren();
    let at = 0;
    for (const run of this.saidRuns) {
      mirror.append(value.slice(at, run.a));
      const word = document.createElement('i');
      word.style.animationDelay = Math.round(run.t - now) + 'ms';
      word.textContent = value.slice(run.a, run.b);
      mirror.append(word);
      at = run.b;
    }
    mirror.append(value.slice(at) + '​');
    this.saying.set(true);
    this.placeMirror();
  }

}
