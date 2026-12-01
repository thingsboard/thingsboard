// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, EventEmitter, inject } from '@angular/core';
import { TbPopoverComponent } from '@shared/components/popover.component';
import { aiReadTime } from '@home/components/ai/ai-question.models';

export interface AiPickedDay {
  date: Date;
  time: string;
}

@Component({
  selector: 'tb-ai-date-panel',
  templateUrl: './ai-date-panel.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class AiDatePanelComponent {

  selected: Date;
  time = '9:00';
  popover: TbPopoverComponent;

  readonly minDate = startOfDay(new Date());
  readonly applied = new EventEmitter<AiPickedDay>();
  timeWrong = false;

  private cd = inject(ChangeDetectorRef);

  select(date: Date): void {
    this.selected = date;
    this.cd.markForCheck();
  }

  typeTime(field: HTMLInputElement): void {
    this.time = field.value;
    this.timeWrong = false;
  }

  settleTime(field: HTMLInputElement): void {
    const time = aiReadTime(field.value);
    if (time) {
      field.value = time;
      this.time = time;
    }
  }

  stepTime(field: HTMLInputElement, minutes: number): void {
    const time = aiReadTime(field.value);
    if (!time) {
      return;
    }
    const [hours, mins] = time.split(':').map(Number);
    const total = (((hours * 60 + mins + minutes) % 1440) + 1440) % 1440;
    field.value = `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`;
    this.time = field.value;
  }

  apply(field: HTMLInputElement): void {
    const time = aiReadTime(field.value);
    if (!time || !this.selected) {
      this.timeWrong = !time;
      this.cd.markForCheck();
      field.focus();
      return;
    }
    this.applied.emit({date: this.selected, time});
  }
}

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}
