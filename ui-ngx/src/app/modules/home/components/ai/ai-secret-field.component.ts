// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, input, model, output, signal } from '@angular/core';
import { AiQuestion } from '@shared/models/solution-creator.models';

@Component({
  selector: 'tb-ai-secret-field',
  templateUrl: './ai-secret-field.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class AiSecretFieldComponent {

  question = input.required<AiQuestion>();
  value = model('');
  disabled = input(false);
  enter = output<Event>();

  readonly shown = signal(false);
  readonly ready = computed(() => !!this.value());

  toggle(field: HTMLInputElement): void {
    this.shown.update(shown => !shown);
    field.focus();
  }
}
