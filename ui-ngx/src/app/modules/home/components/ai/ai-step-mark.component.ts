// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { AiPlanMark } from '@home/components/ai/ai-action.models';

export type AiStepMark = AiPlanMark | 'listen' | 'run' | 'stopped';

@Component({
  selector: 'tb-ai-step-mark',
  template: `
    @switch (mark()) {
      @case ('stopped') {
        <mat-icon class="tb-mat-18 off" aria-hidden="true">stop_circle</mat-icon>
      }
      @case ('listen') {
        <tb-ai-spin kind="listen" aria-hidden="true"></tb-ai-spin>
      }
      @case ('run') {
        <tb-ai-spin kind="think" aria-hidden="true"></tb-ai-spin>
      }
      @default {
        <span [class]="'k-pmark ' + mark()" aria-hidden="true">
          @if (mark() === 'done') {
            <mat-icon>check</mat-icon>
          } @else if (mark() === 'off') {
            <mat-icon>remove</mat-icon>
          }
        </span>
      }
    }
  `,
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false,
  host: {
    'class': 'tb-ai-step-mark'
  }
})
export class AiStepMarkComponent {

  mark = input.required<AiStepMark>();
}
