// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, ElementRef, inject, input, model, output, signal } from '@angular/core';
import { AiQuestion } from '@shared/models/solution-creator.models';
import { aiColorOf, aiHexOf, aiIsFree } from '@home/components/ai/ai-question.models';

export function aiColorReady(question: AiQuestion, value: string): boolean {
  return question.options.some(option => option.label === value) || !!aiHexOf(value);
}

export function aiColorAnswer(question: AiQuestion, value: string): string {
  return question.options.some(option => option.label === value) ? value : aiHexOf(value) ?? '';
}

@Component({
  selector: 'tb-ai-color-field',
  templateUrl: './ai-color-field.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class AiColorFieldComponent {

  question = input.required<AiQuestion>();
  value = model('');
  disabled = input(false);
  enter = output<Event>();

  private elementRef: ElementRef<HTMLElement> = inject(ElementRef);

  readonly colorOf = aiColorOf;
  readonly wrong = signal(false);
  readonly other = computed(() => aiIsFree(this.question()) || !this.question().options.some(option => option.label === this.value()));
  readonly hex = computed(() => this.other() ? aiHexOf(this.value()) : null);
  readonly digits = computed(() => this.value().replace(/^#/, ''));
  readonly ready = computed(() => aiColorReady(this.question(), this.value()));

  pick(label: string): void {
    this.wrong.set(false);
    this.value.set(label);
  }

  openHex(): void {
    if (this.disabled()) {
      return;
    }
    if (!this.other()) {
      this.value.set('#');
    }
    setTimeout(() => this.elementRef.nativeElement.querySelector<HTMLInputElement>('.k-hex-in')?.focus());
  }

  typeHex(field: HTMLInputElement): void {
    if (field.value.startsWith('#')) {
      field.value = field.value.slice(1);
    }
    this.value.set('#' + field.value.trim());
    if (aiHexOf(field.value)) {
      this.wrong.set(false);
    }
  }

  checkHex(field: HTMLInputElement): void {
    this.wrong.set(!!field.value.trim() && !aiHexOf(field.value));
  }

  hexEnter(event: Event, field: HTMLInputElement): void {
    if ((event as KeyboardEvent).isComposing) {
      return;
    }
    event.preventDefault();
    if (aiHexOf(field.value)) {
      this.enter.emit(event);
    } else {
      this.wrong.set(true);
    }
  }

  openPicker(picker: HTMLInputElement, field: HTMLInputElement): void {
    if (this.disabled()) {
      return;
    }
    picker.value = aiHexOf(field.value) ?? '#000000';
    try {
      picker.showPicker();
    } catch {
      picker.click();
    }
  }

  pickColor(picker: HTMLInputElement, field: HTMLInputElement): void {
    field.value = picker.value.slice(1).toUpperCase();
    this.typeHex(field);
  }
}
