// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, ElementRef, inject, input, model, output, Renderer2, signal, ViewContainerRef } from '@angular/core';
import { AiQuestion } from '@shared/models/solution-creator.models';
import { TbPopoverService } from '@shared/components/popover.service';
import { ColorPickerPanelComponent } from '@shared/components/color-picker/color-picker-panel.component';
import tinycolor from 'tinycolor2';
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
  private popoverService = inject(TbPopoverService);
  private renderer = inject(Renderer2);
  private viewContainerRef = inject(ViewContainerRef);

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

  openPicker(trigger: HTMLElement, field: HTMLInputElement): void {
    if (this.disabled()) {
      return;
    }
    if (this.popoverService.hasPopover(trigger)) {
      this.popoverService.hidePopover(trigger);
      return;
    }
    const popover = this.popoverService.displayPopover({
      trigger,
      renderer: this.renderer,
      hostView: this.viewContainerRef,
      componentType: ColorPickerPanelComponent,
      preferredPlacement: ['bottomLeft', 'bottom', 'topLeft', 'top'],
      context: {color: this.hex() ?? '#305680', disableAlpha: true, colorCancelButton: true},
      showCloseButton: false,
      popoverContentStyle: {padding: '12px 4px 12px 12px'},
      isModal: true
    });
    popover.tbComponentRef.instance.popover = popover;
    popover.tbComponentRef.instance.colorSelected.subscribe((color: string) => {
      popover.hide();
      field.value = tinycolor(color).toHex().toUpperCase();
      this.typeHex(field);
    });
    popover.tbComponentRef.instance.colorCancelDialog.subscribe(() => popover.hide());
  }
}
