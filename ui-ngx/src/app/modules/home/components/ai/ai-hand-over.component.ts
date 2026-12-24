// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { readStored, writeStored } from '@core/local-storage/stored';
import { afterNextRender, AfterViewChecked, Component, computed, DestroyRef, effect, ElementRef, EventEmitter, inject, Injector, input, NgZone, Output, signal, untracked, viewChild } from '@angular/core';
import { of, Subscription, timer } from 'rxjs';
import { catchError, concatMap, filter, map, take } from 'rxjs/operators';
import { AiFile, aiFileMark, aiFileName } from '@home/components/ai/ai-file.models';
import { aiFold, aiRevealOpened } from '@home/components/ai/ai-disclosure.component';
import { Clipboard } from '@angular/cdk/clipboard';
import { TranslateService } from '@ngx-translate/core';
import { AI_TEST_MARKER, AiConnectionCheck, aiFreshReadings, AiHandOver, AiReading, aiTestReadings, AiTestValue } from '@home/components/ai/ai-action.models';
import { aiClockText } from '@home/components/ai/ai-text';
import { AttributeService } from '@core/http/attribute.service';
import { EntityType } from '@shared/models/entity-type.models';
import { aiFenceMeta, announceCopied, codeTabGroup, codeTabsBlock, decorateCodeBlocks } from '@home/components/ai/ai-code-block';

export interface AiHandOverWait {
  running: boolean;
  startedAt: number;
  progress?: string;
  endedAt?: number;
  check?: AiConnectionCheck | null;
  test?: AiTestValue;
  watch?: AiHandOverWatch;
}

export interface AiHandOverWatch {
  key: string;
  deviceId: string;
  since: number;
  until: number;
}

export interface AiHandOverWatchEnd {
  key: string;
  kind: 'arrived' | 'ended' | 'stopped';
  at: number;
  readings?: AiReading[];
}

const WATCH_POLL_MS = 5000;

const MIN_SILENCE_MS = 120000;
const MAX_SILENCE_MS = 300000;
const OS_LABELS: Record<string, string> = {macos: 'macOS', windows: 'Windows', linux: 'Linux'};

function localOs(): string {
  const platform = navigator.userAgent;
  return /Windows/i.test(platform) ? 'windows' : /Mac/i.test(platform) ? 'macos' : 'linux';
}
const COPIED_MS = 1500;
const PROGRESS_KEY = 'tb.ai.handOver.';
const PROGRESS_INDEX = 'tb.ai.handOvers';
const MAX_SAVED_PROGRESS = 50;
const WATCH_KEY = 'tb.ai.handOverWatch.';
const WATCH_INDEX = 'tb.ai.handOverWatches';

export interface AiHandOverProgress {
  title: string;
  choice?: string;
  ticks: number[];
  ticked: string[];
  steps: number;
}

export function aiHandOverProgress(cardId: string): AiHandOverProgress | null {
  if (!cardId) {
    return null;
  }
  try {
    const saved = readStored(PROGRESS_KEY + cardId);
    return saved ? JSON.parse(saved) as AiHandOverProgress : null;
  } catch {
    return null;
  }
}

function saveIndexed(prefix: string, index: string, id: string, value: string): void {
  writeStored(prefix + id, value);
  let saved: string[] = [];
  try {
    saved = JSON.parse(readStored(index) ?? '[]');
  } catch {
    saved = [];
  }
  const kept = [...saved.filter(other => other !== id), id];
  kept.slice(0, Math.max(0, kept.length - MAX_SAVED_PROGRESS)).forEach(other => writeStored(prefix + other, null));
  writeStored(index, JSON.stringify(kept.slice(-MAX_SAVED_PROGRESS)));
}

function aiSaveHandOverProgress(cardId: string, progress: AiHandOverProgress): void {
  if (cardId) {
    saveIndexed(PROGRESS_KEY, PROGRESS_INDEX, cardId, JSON.stringify(progress));
  }
}

export function aiHandOverWatchEnd(key: string): AiHandOverWatchEnd | undefined {
  try {
    const saved = key ? readStored(WATCH_KEY + key) : null;
    return saved ? JSON.parse(saved) as AiHandOverWatchEnd : undefined;
  } catch {
    return undefined;
  }
}

export function aiSaveHandOverWatchEnd(end: AiHandOverWatchEnd): void {
  if (end.key) {
    saveIndexed(WATCH_KEY, WATCH_INDEX, end.key, JSON.stringify(end));
  }
}

@Component({
  selector: 'tb-ai-hand-over',
  templateUrl: './ai-hand-over.component.html',
  standalone: false
})
export class AiHandOverComponent implements AfterViewChecked {

  handOver = input.required<AiHandOver>();
  wait = input<AiHandOverWait | null>(null);
  time = input<number>(0);
  files = input<ReadonlyMap<string, AiFile>>(new Map());
  cardId = input<string>('');
  testRequest = input(0);

  private handledTest = 0;

  private testRequested = effect(() => {
    const request = this.testRequest();
    if (request > this.handledTest) {
      this.handledTest = request;
      untracked(() => this.sendTest());
    }
  });
  canListenAgain = input(false);

  @Output() prompt = new EventEmitter<string>();

  @Output() stop = new EventEmitter<void>();
  @Output() compose = new EventEmitter<string>();
  @Output() openFile = new EventEmitter<AiFile>();
  @Output() listenAgain = new EventEmitter<void>();
  @Output() testSent = new EventEmitter<void>();
  @Output() watchEnded = new EventEmitter<AiHandOverWatchEnd>();

  readonly fileMark = aiFileMark;
  readonly fileName = aiFileName;

  private host = inject(ElementRef<HTMLElement>);
  private translate = inject(TranslateService);
  private clipboard = inject(Clipboard);
  private attributeService = inject(AttributeService);
  private injector = inject(Injector);
  private watched: string | null = null;
  private watchSub: Subscription | null = null;
  private sentNote = viewChild<ElementRef<HTMLElement>>('sentNote');
  private listenAgainButton = viewChild('listenAgainButton', {read: ElementRef});
  private stoppedRow = viewChild<ElementRef<HTMLElement>>('stoppedRow');

  private watching = effect(() => {
    const wait = this.wait();
    const watch = wait?.running ? wait.watch ?? null : null;
    untracked(() => this.watch(watch));
  });

  readonly picked = signal<string | null>(null);
  readonly ticked = signal<ReadonlySet<number>>(new Set());
  readonly shown = signal<ReadonlySet<string>>(new Set());
  readonly copied = signal<string | null>(null);
  readonly now = signal(Date.now());
  private readonly fold = aiFold();

  readonly open = this.fold.open;
  readonly testState = signal<'idle' | 'sending' | 'sent' | 'failed'>('idle');
  readonly testAt = signal(0);
  readonly testError = signal('');
  readonly lastTickAt = signal(0);

  readonly choiceValue = computed(() => this.picked() ?? this.handOver().choice?.value ?? null);
  readonly steps = computed(() => {
    const picked = this.handOver().choice?.options.find(option => option.id === this.choiceValue());
    return picked?.steps?.length ? picked.steps : this.handOver().steps;
  });
  readonly choiceText = computed(() => this.handOver().choice?.options.find(option => option.id === this.choiceValue())?.text ?? '');

  readonly arrived = computed(() => this.wait()?.check?.dataArriving === true);
  readonly folded = computed(() => this.arrived() && !this.open());
  readonly arrivedLine = computed(() => {
    const wait = this.wait();
    const arrivedAt = wait?.check?.arrivedAt ?? wait?.endedAt;
    const at = arrivedAt ? aiClockText(arrivedAt, this.translate.currentLang) : '';
    return this.translate.instant('ai-assistant.hand-over.arrived-' + (this.handOver().waitFor ?? 'message'), {time: at});
  });

  readonly waiting = computed(() => !!this.wait()?.running);
  readonly canSendTest = computed(() => !!this.handOver().test?.sample && this.handOver().waitFor === 'message');
  readonly sentTest = computed<AiTestValue | null>(() => {
    if (this.testState() === 'sent') {
      return {at: this.testAt(), readings: aiTestReadings(this.handOver().test?.sample)};
    }
    return this.wait()?.test ?? null;
  });
  readonly sentTestTitle = computed(() => {
    const test = this.sentTest();
    const time = test ? aiClockText(test.at, this.translate.currentLang) : '';
    return this.translate.instant(this.stopped() ? 'ai-assistant.hand-over.test-sent-stopped' : 'ai-assistant.hand-over.test-sent', {time});
  });
  readonly testNote = computed(() => this.testState() === 'failed'
    ? this.translate.instant('ai-assistant.hand-over.test-failed', {error: this.testError()}) : '');
  readonly elapsed = computed(() => Math.max(0, this.now() - (this.wait()?.startedAt ?? this.now())));
  readonly clock = computed(() => {
    const seconds = Math.floor(this.elapsed() / 1000);
    return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
  });
  readonly silenceMs = computed(() => Math.min(MAX_SILENCE_MS,
    Math.max(MIN_SILENCE_MS, 2 * 1000 * (this.handOver().waitFor === 'gateway' ? 0 : this.handOver().intervalSeconds ?? 0))));
  readonly silent = computed(() => Math.max(0, this.now() - Math.max(this.wait()?.startedAt ?? this.now(), this.lastTickAt())));
  readonly quiet = computed(() => this.waiting() && this.silent() >= this.silenceMs());
  readonly quietMinutes = computed(() => Math.max(2, Math.floor(this.silent() / 60000)));
  readonly undecoded = computed(() => this.wait()?.check?.failedStep === 'decoded');
  readonly stopped = computed(() => {
    const wait = this.wait();
    return !!wait && !wait.running && !!wait.check && !wait.check.dataArriving;
  });
  readonly stoppedAt = computed(() => {
    const at = this.wait()?.endedAt;
    return at ? aiClockText(at, this.translate.currentLang) : '';
  });

  constructor() {
    const zone = inject(NgZone);
    let timer: ReturnType<typeof setInterval> | null = null;
    const stopTimer = () => {
      if (timer) {
        clearInterval(timer);
        timer = null;
      }
    };
    effect(() => {
      if (this.waiting()) {
        untracked(() => this.now.set(Date.now()));
        if (!timer) {
          timer = zone.runOutsideAngular(() => setInterval(() => this.now.set(Date.now()), 1000));
        }
      } else {
        stopTimer();
      }
    });
    inject(DestroyRef).onDestroy(() => {
      stopTimer();
      this.clearWatch();
    });
    effect(() => {
      const saved = aiHandOverProgress(this.cardId());
      untracked(() => {
        if (saved?.choice) {
          this.picked.set(saved.choice);
        }
        this.ticked.set(new Set(saved?.ticks ?? []));
      });
    });
    effect(() => {
      this.choiceText();
      this.steps();
      this.handOver();
      this.folded();
      setTimeout(() => this.decorate());
    });
  }

  md(text: string): string {
    return aiFenceMeta(text);
  }

  ngAfterViewChecked(): void {
    if ((this.host.nativeElement as HTMLElement).querySelector('.k-test-slot:empty')) {
      this.decorate();
    }
  }

  decorate(): void {
    const root = this.host.nativeElement as HTMLElement;
    const test = this.handOver().test;
    root.querySelectorAll<HTMLElement>('.k-test-slot:empty').forEach(slot => {
      if (!test) {
        return;
      }
      const order = ['macos', 'windows', 'linux'];
      const tabs = [...test.commands].sort((a, b) => order.indexOf(a.os) - order.indexOf(b.os)).map(command => ({id: command.os, label: OS_LABELS[command.os], text: command.command,
        lang: command.os === 'windows' ? 'powershell' : 'shell'}));
      const preferred = codeTabGroup('os') ?? localOs();
      const initial = Math.max(0, tabs.findIndex(tab => tab.id === preferred));
      slot.append(codeTabsBlock(tabs, 'shell', this.translate, text => this.clipboard.copy(text), initial, undefined, {group: 'os'}));
    });
    decorateCodeBlocks(root, this.translate, text => this.clipboard.copy(text));
  }

  waitLabel(): string {
    return this.translate.instant('ai-assistant.hand-over.wait-' + (this.handOver().waitFor ?? 'message'));
  }

  pick(id: string): void {
    this.picked.set(id);
    this.ticked.set(new Set());
    this.saveProgress();
  }

  tick(index: number): void {
    const next = new Set(this.ticked());
    if (next.has(index)) {
      next.delete(index);
    } else {
      next.add(index);
    }
    this.ticked.set(next);
    this.lastTickAt.set(Date.now());
    this.saveProgress();
  }

  private saveProgress(): void {
    const steps = this.steps();
    aiSaveHandOverProgress(this.cardId(), {
      title: this.handOver().title,
      choice: this.picked() ?? undefined,
      ticks: [...this.ticked()],
      ticked: steps.filter((_, index) => this.done(index)).map(step => step.title),
      steps: steps.length
    });
  }

  done(index: number): boolean {
    return this.ticked().has(index) !== (this.steps()[index]?.done === true);
  }

  reveal(key: string): void {
    const next = new Set(this.shown());
    if (next.has(key)) {
      next.delete(key);
    } else {
      next.add(key);
    }
    this.shown.set(next);
  }

  masked(value: string): string {
    return value.length > 8 ? value.slice(0, 4) + '••••••••' + value.slice(-4) : '••••••••';
  }

  copy(key: string, value: string): void {
    if (this.clipboard.copy(value)) {
      this.copied.set(key);
      announceCopied(this.translate.instant('ai-assistant.copied'));
      setTimeout(() => this.copied.set(null), COPIED_MS);
    }
  }

  stopListening(): void {
    const watch = this.wait()?.watch;
    if (watch) {
      this.endWatch({key: watch.key, kind: 'stopped', at: Date.now()});
      afterNextRender(() => (this.listenAgainButton()?.nativeElement ?? this.stoppedRow()?.nativeElement)?.focus(), {injector: this.injector});
    } else {
      this.stop.emit();
    }
  }

  private watch(watch: AiHandOverWatch | null): void {
    if (watch?.key === this.watched) {
      return;
    }
    this.clearWatch();
    if (!watch) {
      return;
    }
    this.watched = watch.key;
    this.watchSub = timer(0, WATCH_POLL_MS).pipe(
      filter(() => Date.now() >= watch.until || !document.hidden),
      concatMap(() => Date.now() >= watch.until
        ? of<AiHandOverWatchEnd>({key: watch.key, kind: 'ended', at: watch.until})
        : this.attributeService.getEntityTimeseriesLatest({entityType: EntityType.DEVICE, id: watch.deviceId}, undefined, true,
          {ignoreLoading: true, ignoreErrors: true}).pipe(
          map(data => aiFreshReadings(data, watch.since)),
          map((fresh): AiHandOverWatchEnd | null => fresh.readings.length
            ? {key: watch.key, kind: 'arrived', at: fresh.at || Date.now(), readings: fresh.readings} : null),
          catchError(() => of(null)))),
      filter((end): end is AiHandOverWatchEnd => !!end),
      take(1)
    ).subscribe(end => this.endWatch(end));
  }

  private endWatch(end: AiHandOverWatchEnd): void {
    this.clearWatch();
    this.watchEnded.emit(end);
  }

  private clearWatch(): void {
    this.watchSub?.unsubscribe();
    this.watchSub = null;
    this.watched = null;
  }

  async sendTest(): Promise<void> {
    const test = this.handOver().test;
    if (!test?.sample || !test.accessToken || this.testState() === 'sending') {
      return;
    }
    this.testState.set('sending');
    const ts = Date.now();
    try {
      const response = await fetch(`/api/v1/${encodeURIComponent(test.accessToken)}/telemetry`, {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify({ts, values: {...test.sample, [AI_TEST_MARKER]: true}})
      });
      if (!response.ok) {
        throw new Error(`HTTP ${response.status}`);
      }
      this.testAt.set(ts);
      this.testState.set('sent');
      this.testSent.emit();
      announceCopied(this.sentTestTitle());
      afterNextRender(() => this.sentNote()?.nativeElement.focus(), {injector: this.injector});
    } catch (error) {
      this.testError.set(error instanceof Error ? error.message : String(error));
      this.testState.set('failed');
    }
  }

  unfold(): void {
    this.open.set(true);
    aiRevealOpened(this.host.nativeElement);
  }

  startPaste(intro: string): void {
    this.compose.emit(intro + '\n');
  }

  say(key: string): void {
    this.prompt.emit(this.translate.instant(key));
  }
}
