// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import { booleanAttribute, Directive, ElementRef, input, OnInit, Renderer2 } from '@angular/core';
import { MatTooltip, TooltipPosition } from '@angular/material/tooltip';
import { ContentObserver } from '@angular/cdk/observers';
import { merge } from 'rxjs';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';

@Directive({
    selector: '[tbTruncateWithTooltip]',
    hostDirectives: [{
            directive: MatTooltip,
            inputs: ['matTooltipClass', 'matTooltipTouchGestures'],
        }],
    standalone: false
})
export class TruncateWithTooltipDirective implements OnInit {

  text = input<string>(undefined, {alias: 'tbTruncateWithTooltip'});

  tooltipEnabled = input(true, {transform: booleanAttribute});

  position = input<TooltipPosition>('above');

  constructor(
    private elementRef: ElementRef<HTMLElement>,
    private renderer: Renderer2,
    private tooltip: MatTooltip,
    private contentObserver: ContentObserver
  ) {
    merge(toObservable(this.text), this.contentObserver.observe(this.elementRef)).pipe(
      takeUntilDestroyed()
    ).subscribe(() => {
      this.tooltip.message = this.text() || this.elementRef.nativeElement.textContent.trim()
    })
  }

  ngOnInit(): void {
    this.applyTruncationStyles();
    this.tooltip.position = this.position();
    this.showTooltipOnOverflow();
  }

  private showTooltipOnOverflow() {
    const show = this.tooltip.show.bind(this.tooltip);
    this.tooltip.show = (...args: Parameters<MatTooltip['show']>) => {
      if (this.tooltipEnabled() && this.isOverflown()) {
        show(...args);
      }
    };
  }

  private applyTruncationStyles(): void {
    this.renderer.setStyle(this.elementRef.nativeElement, 'white-space', 'nowrap');
    this.renderer.setStyle(this.elementRef.nativeElement, 'overflow', 'hidden');
    this.renderer.setStyle(this.elementRef.nativeElement, 'text-overflow', 'ellipsis');
  }

  private isOverflown(): boolean {
    const element = this.elementRef.nativeElement;
    if (element.clientWidth < element.scrollWidth) {
      return true;
    }
    // scrollWidth is rounded, so text that overflows by a fraction of a pixel is measured directly.
    const range = element.ownerDocument.createRange();
    range.selectNodeContents(element);
    return range.getBoundingClientRect().width > element.getBoundingClientRect().width;
  }
}
