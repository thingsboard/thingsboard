// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Directive, ElementRef, inject, input, OnDestroy, OnInit, Renderer2, TemplateRef } from '@angular/core';
import { Subscription } from 'rxjs';
import { TbPopoverDirective } from '@shared/components/popover.component';

const SHOW_DELAY = 0.35;
const HIDE_DELAY = 0.08;
const TIP_ID = 'tb-ai-tip';

const openTip: { current: AiTipDirective | null } = {current: null};

@Directive({
  selector: '[tbAiTip]',
  standalone: false,
  host: {
    '(pointerenter)': 'onPointerEnter($event)',
    '(mouseenter)': 'onMouseEnter($event)',
    '(focus)': 'onFocus()',
    '(blur)': 'onBlur()',
    '(pointerdown)': 'onPointerDown($event)',
    '(click)': 'onClick()'
  }
})
export class AiTipDirective implements OnInit, OnDestroy {

  private popover = inject(TbPopoverDirective, {self: true});
  private elementRef = inject<ElementRef<HTMLElement>>(ElementRef);
  private renderer = inject(Renderer2);

  readonly template = input<TemplateRef<void>>(undefined, {alias: 'tbAiTip'});

  readonly tbAiTipTap = input(false);

  private pointerType: string;
  private visibleSubscription: Subscription;
  private unlistenKeydown: () => void;
  private unlistenOutside: () => void;

  private get trigger(): HTMLElement {
    return this.elementRef.nativeElement;
  }

  ngOnInit(): void {
    this.popover.content = this.template();
    this.popover.trigger = 'hover';
    this.popover.placement = ['top', 'topRight', 'topLeft', 'bottom', 'bottomRight', 'bottomLeft'];
    this.popover.showCloseButton = false;
    this.popover.mouseEnterDelay = SHOW_DELAY;
    this.popover.mouseLeaveDelay = HIDE_DELAY;
    this.popover.overlayClassName = 'tb-ai-tip';
    this.visibleSubscription = this.popover.visibleChange.subscribe(visible => visible ? this.onShown() : this.onHidden());
  }

  ngOnDestroy(): void {
    this.visibleSubscription?.unsubscribe();
    this.onHidden();
  }

  onPointerEnter(event: PointerEvent): void {
    this.pointerType = event.pointerType;
    const other = openTip.current !== this ? openTip.current : null;
    this.popover.mouseEnterDelay = other ? 0 : SHOW_DELAY;
    other?.popover.hide();
  }

  onMouseEnter(event: MouseEvent): void {
    if (this.pointerType === 'touch') {
      event.stopImmediatePropagation();
    }
  }

  onFocus(): void {
    if (this.trigger.matches(':focus-visible')) {
      this.popover.show();
    }
  }

  onBlur(): void {
    this.popover.hide();
  }

  onPointerDown(event: PointerEvent): void {
    this.pointerType = event.pointerType;
  }

  onClick(): void {
    if (this.tbAiTipTap() && this.pointerType === 'touch') {
      if (openTip.current === this) {
        this.popover.hide();
      } else {
        this.popover.mouseEnterDelay = 0;
        this.popover.show();
        this.armTapClose();
      }
      return;
    }
    this.popover.hide();
  }

  private armTapClose(): void {
    this.unlistenOutside?.();
    setTimeout(() => {
      this.unlistenOutside = this.renderer.listen('document', 'pointerdown', (event: PointerEvent) => {
        if (!this.trigger.contains(event.target as Node)) {
          this.popover.hide();
        }
      });
    });
  }

  private onShown(): void {
    if (openTip.current !== this) {
      openTip.current?.popover.hide();
    }
    openTip.current = this;
    this.unlistenKeydown?.();
    this.unlistenKeydown = this.renderer.listen('document', 'keydown', (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        this.popover.hide();
      }
    });
    Promise.resolve().then(() => {
      const pane = this.popover.component?.overlay?.overlayRef?.overlayElement;
      const tip = pane?.querySelector('.tb-popover-inner');
      if (openTip.current === this && tip) {
        this.renderer.setStyle(pane, 'pointer-events', 'none');
        tip.id = TIP_ID;
        this.trigger.setAttribute('aria-describedby', TIP_ID);
      }
    });
  }

  private onHidden(): void {
    if (openTip.current === this) {
      openTip.current = null;
    }
    this.unlistenOutside?.();
    this.unlistenOutside = null;
    this.unlistenKeydown?.();
    this.unlistenKeydown = null;
    this.trigger.removeAttribute('aria-describedby');
  }
}
