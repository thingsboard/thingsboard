// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, DestroyRef, inject, input, linkedSignal, NgZone, OnInit, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { AiSpinKind, aiWorkClock } from '@home/components/ai/ai-action.models';

const CLOCK_AFTER_MS = 10_000;
const STILL_AFTER_MS = 30_000;
const LONGER_AFTER_MS = 90_000;

@Component({
  selector: 'tb-ai-work-line',
  template: `
    <tb-ai-spin [kind]="kind()"></tb-ai-spin>
    @for (words of [say()]; track words) {
      <span class="say" [class.still]="kind() === 'stop'">{{ words }}</span>
    }
    @if (tail(); as text) {
      <span class="clock" aria-hidden="true">{{ text }}</span>
    }
  `,
  styleUrls: ['./ai-work-line.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush,
  host: {
    'role': 'status',
    '[attr.aria-label]': 'say()'
  }
})
export class AiWorkLineComponent implements OnInit {

  words = input.required<string>();

  kind = input<AiSpinKind>('think');

  since = input<number>(Date.now());

  held = input(false);

  mid = input<string | null>(null);

  private now = signal(Date.now());

  private elapsed = computed(() => Math.max(0, this.now() - this.since()));

  private shown = computed(() => ({words: this.words(), since: this.since()}), {
    equal: (a, b) => a.words === b.words && a.since === b.since
  });

  private wordsSince = linkedSignal<{words: string; since: number}, number>({
    source: this.shown,
    computation: (shown, previous) => !previous || previous.source.since !== shown.since ? shown.since : Date.now()
  });

  say = computed(() => {
    const words = this.words();
    const mid = this.mid();
    if (this.held() || this.now() - this.wordsSince() < STILL_AFTER_MS || !words || !mid) {
      return words;
    }
    return this.translate.instant('ai-assistant.work.still', {words: mid});
  });

  tail = computed(() => {
    if (this.held()) {
      return undefined;
    }
    const elapsed = this.elapsed();
    const parts: string[] = [];
    if (this.kind() === 'gen') {
      parts.push(this.translate.instant(elapsed < LONGER_AFTER_MS ? 'ai-assistant.work.estimate-minute' : 'ai-assistant.work.taking-longer'));
    }
    if (elapsed >= CLOCK_AFTER_MS) {
      parts.push(aiWorkClock(elapsed));
    }
    return parts.join(' · ') || undefined;
  });

  private translate = inject(TranslateService);
  private zone = inject(NgZone);
  private destroyRef = inject(DestroyRef);

  ngOnInit(): void {
    const timer = this.zone.runOutsideAngular(() => setInterval(() => this.zone.run(() => this.now.set(Date.now())), 1000));
    this.destroyRef.onDestroy(() => clearInterval(timer));
  }
}
