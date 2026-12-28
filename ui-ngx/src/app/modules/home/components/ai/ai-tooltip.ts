// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Directive, ElementRef, inject, Provider } from '@angular/core';
import { MAT_TOOLTIP_DEFAULT_OPTIONS, MatTooltip, MatTooltipDefaultOptions } from '@angular/material/tooltip';

export const AI_TOOLTIP_OPTIONS: MatTooltipDefaultOptions = {
  showDelay: 500,
  hideDelay: 0,
  touchendHideDelay: 1500,
  disableTooltipInteractivity: true,
  tooltipClass: 'tb-ai-tip'
};

export const AI_TOOLTIP_PROVIDERS: Provider[] = [{provide: MAT_TOOLTIP_DEFAULT_OPTIONS, useValue: AI_TOOLTIP_OPTIONS}];

const NEXT_AT_ONCE_MS = 400;

let lastTipAt = 0;

function focusedByKeyboard(element: HTMLElement): boolean {
  return element.matches(':focus-visible');
}

@Directive({
  selector: '[matTooltip]',
  standalone: false,
  host: {
    '(mouseenter)': 'onEnter()',
    '(mouseleave)': 'onLeave()',
    '(focus)': 'onFocus()'
  }
})
export class AiTooltipChainDirective {

  private tooltip = inject(MatTooltip, {self: true});
  private host = inject<ElementRef<HTMLElement>>(ElementRef);
  private inChat = inject(MAT_TOOLTIP_DEFAULT_OPTIONS, {optional: true}) === AI_TOOLTIP_OPTIONS;

  onEnter(): void {
    if (this.inChat) {
      this.tooltip.showDelay = Date.now() - lastTipAt < NEXT_AT_ONCE_MS ? 0 : AI_TOOLTIP_OPTIONS.showDelay;
    }
  }

  onLeave(): void {
    if (this.inChat && this.tooltip._isTooltipVisible()) {
      lastTipAt = Date.now();
    }
  }

  onFocus(): void {
    if (this.inChat && !this.tooltip.disabled && focusedByKeyboard(this.host.nativeElement)) {
      this.tooltip.show(0);
    }
  }
}

@Directive({
  selector: '[aiTipIfCut]',
  standalone: false,
  host: {
    '(mouseenter)': 'check()',
    '(focus)': 'onFocus()'
  }
})
export class AiTipIfCutDirective {

  private tooltip = inject(MatTooltip, {self: true});
  private host = inject<ElementRef<HTMLElement>>(ElementRef);

  check(): void {
    const element = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-cut') ?? this.host.nativeElement;
    this.tooltip.disabled = element.scrollWidth <= element.clientWidth + 1;
  }

  onFocus(): void {
    this.check();
    if (!this.tooltip.disabled && focusedByKeyboard(this.host.nativeElement)) {
      this.tooltip.show(0);
    }
  }
}
