// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Directive, ElementRef, HostListener, inject, Provider } from '@angular/core';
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

@Directive({
  selector: '[matTooltip]',
  standalone: true
})
export class AiTooltipChainDirective {

  private tooltip = inject(MatTooltip, {self: true});
  private host = inject<ElementRef<HTMLElement>>(ElementRef);

  @HostListener('mouseenter')
  onEnter(): void {
    if (this.inChat()) {
      this.tooltip.showDelay = Date.now() - lastTipAt < NEXT_AT_ONCE_MS ? 0 : AI_TOOLTIP_OPTIONS.showDelay;
    }
  }

  @HostListener('mouseleave')
  onLeave(): void {
    if (this.inChat() && this.tooltip._isTooltipVisible()) {
      lastTipAt = Date.now();
    }
  }

  @HostListener('focus')
  onFocus(): void {
    if (this.inChat()) {
      this.tooltip.showDelay = this.host.nativeElement.matches(':focus-visible') ? 0 : AI_TOOLTIP_OPTIONS.showDelay;
    }
  }

  private inChat(): boolean {
    return (this.tooltip.tooltipClass as string | string[]) === AI_TOOLTIP_OPTIONS.tooltipClass;
  }
}

@Directive({
  selector: '[aiTipIfCut]',
  standalone: true
})
export class AiTipIfCutDirective {

  private tooltip = inject(MatTooltip, {self: true});
  private host = inject<ElementRef<HTMLElement>>(ElementRef);

  @HostListener('mouseenter')
  @HostListener('focus')
  check(): void {
    const element = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-cut') ?? this.host.nativeElement;
    this.tooltip.disabled = element.scrollWidth <= element.clientWidth + 1;
  }
}
