// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
import {
  AfterViewInit,
  booleanAttribute,
  DestroyRef,
  Directive,
  ElementRef,
  input,
  NgZone,
  OnInit,
  Renderer2
} from '@angular/core';
import { MatTooltip, TooltipPosition } from '@angular/material/tooltip';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';

@Directive({
    selector: '[tbTruncateWithTooltip]',
    hostDirectives: [{
            directive: MatTooltip,
            inputs: ['matTooltipClass', 'matTooltipTouchGestures'],
        }],
    standalone: false
})
export class TruncateWithTooltipDirective implements OnInit, AfterViewInit {

  text = input<string>(undefined, {alias: 'tbTruncateWithTooltip'});

  tooltipEnabled = input(true, {transform: booleanAttribute});

  position = input<TooltipPosition>('above');

  constructor(
    private elementRef: ElementRef<HTMLElement>,
    private renderer: Renderer2,
    private tooltip: MatTooltip,
    private ngZone: NgZone,
    private destroyRef: DestroyRef
  ) {
    toObservable(this.text).pipe(
      takeUntilDestroyed()
    ).subscribe(() => this.updateMessage());
  }

  ngOnInit(): void {
    this.applyTruncationStyles();
    this.tooltip.position = this.position();
    this.showTooltipOnOverflow();
  }

  ngAfterViewInit(): void {
    this.updateMessage();
    // Watched outside Angular: an observer in the zone would run change detection for every instance as it renders.
    this.ngZone.runOutsideAngular(() => {
      const observer = new MutationObserver(() => {
        if (this.message() !== this.tooltip.message) {
          this.ngZone.run(() => this.updateMessage());
        }
      });
      observer.observe(this.elementRef.nativeElement, {characterData: true, childList: true, subtree: true});
      this.destroyRef.onDestroy(() => observer.disconnect());
    });
  }

  private message(): string {
    return (this.text() || this.elementRef.nativeElement.textContent).trim();
  }

  private updateMessage(): void {
    this.tooltip.message = this.message();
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
