// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, inject, input, model, output, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { AiQuestion } from '@shared/models/solution-creator.models';
import { aiLocale, aiNumberReady, aiReadNumber, aiSayNumber, aiStepDecimals } from '@home/components/ai/ai-question.models';

@Component({
  selector: 'tb-ai-number-field',
  templateUrl: './ai-number-field.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class AiNumberFieldComponent {

  question = input.required<AiQuestion>();
  value = model('');
  disabled = input(false);
  enter = output<Event>();

  private translate = inject(TranslateService);
  private touched = signal(false);

  readonly ready = computed(() => aiNumberReady(this.value(), this.locale()));
  readonly wrong = computed(() => this.touched() && !!this.value().trim() && !this.ready());
  readonly size = computed(() => this.question().number?.size === 'short' ? 's' : this.question().number?.size === 'medium' ? 'm' : 'l');
  readonly step = computed(() => this.question().number?.step > 0 ? this.question().number.step : 1);

  typed(field: HTMLInputElement): void {
    this.value.set(field.value);
  }

  stepBy(field: HTMLInputElement, direction: number): void {
    if (this.disabled()) {
      return;
    }
    const current = aiReadNumber(field.value, this.locale());
    const base = isNaN(current) ? (this.question().number?.suggested ?? 0) : current;
    const decimals = Math.max(aiStepDecimals(this.step()), isNaN(current) ? 0 : aiStepDecimals(current));
    field.value = aiSayNumber(+(base + direction * this.step()).toFixed(decimals), this.locale());
    this.touched.set(false);
    this.value.set(field.value);
    field.focus();
  }

  settle(): void {
    this.touched.set(true);
  }

  onEnter(event: Event): void {
    if ((event as KeyboardEvent).isComposing) {
      return;
    }
    if (!this.ready()) {
      event.preventDefault();
      this.touched.set(true);
      return;
    }
    this.enter.emit(event);
  }

  private locale(): string {
    return aiLocale(this.translate.currentLang);
  }
}
