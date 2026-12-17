// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, computed, effect, ElementRef, EventEmitter, inject, input, Output, signal } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { decorateReferences } from '@home/components/ai/ai-references';
import { AiPlanProgress, AiPlanStep, aiPlanStatus } from '@home/components/ai/ai-action.models';
import { aiFold } from '@home/components/ai/ai-disclosure.component';

export type AiPlanRunMode = 'auto' | 'plan' | 'stepByStep';

export interface AiPlanRun {
  mode: AiPlanRunMode;
  skipped: number[];
}


@Component({
  selector: 'tb-ai-plan',
  templateUrl: './ai-plan.component.html',
  standalone: false
})
export class AiPlanComponent {

  steps = input.required<AiPlanStep[]>();
  progress = input<AiPlanProgress | null>(null);
  gate = input(false);
  autoApprove = input(false);
  starting = input(false);
  replacedAfter = input<number | null>(null);

  private fold = aiFold();

  open = this.fold.open;

  @Output() run = new EventEmitter<AiPlanRun>();
  @Output() changeRequested = new EventEmitter<void>();

  private cleared = signal<ReadonlySet<number>>(new Set());

  private host = inject(ElementRef<HTMLElement>);
  private translate = inject(TranslateService);

  private chips = effect(() => {
    const steps = this.steps();
    this.open();
    this.folded();
    setTimeout(() => {
      const whats = (this.host.nativeElement as HTMLElement).querySelectorAll<HTMLElement>('.k-plan li .k-what');
      steps.forEach((step, index) => {
        if (step.makes?.length && whats[index]) {
          decorateReferences(whats[index], step.makes.map(made => ({name: made.name, entityType: made.type, id: ''})));
        }
      });
    });
  });

  status = computed(() => aiPlanStatus(this.steps(), this.progress()));

  marks = computed(() => this.status().marks);

  counted = computed(() => this.gate()
    ? this.steps().filter((step, index) => !step.optional || !this.cleared().has(index)).length
    : this.status().counted);

  done = computed(() => this.status().done);

  finished = computed(() => !this.gate() && this.status().finished);

  folded = computed(() => this.replacedAfter() !== null || this.finished());

  foldText = computed(() => {
    const translate = this.translate;
    return this.replacedAfter() !== null
      ? translate.instant('ai-assistant.plan.replaced', {done: this.replacedAfter(), count: this.counted()})
      : translate.instant('ai-assistant.plan.folded', {done: this.done(), count: this.counted()});
  });

  toggleFold(): void {
    this.fold.toggle();
  }

  parts(text: string): {text: string; code: boolean}[] {
    return text.split('`').map((part, index) => ({text: part, code: index % 2 === 1})).filter(part => part.text);
  }

  checked(index: number): boolean {
    return !this.cleared().has(index);
  }

  toggle(index: number): void {
    this.cleared.update(set => {
      const next = new Set(set);
      if (next.has(index)) {
        next.delete(index);
      } else {
        next.add(index);
      }
      return next;
    });
  }

  start(mode: AiPlanRunMode): void {
    if (this.starting()) {
      return;
    }
    const skipped = this.steps().map((step, index) => step.optional && this.cleared().has(index) ? index + 1 : 0).filter(Boolean);
    this.run.emit({mode, skipped});
  }

}
