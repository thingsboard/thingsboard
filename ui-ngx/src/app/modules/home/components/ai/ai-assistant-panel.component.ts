// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { AI_TOOLTIP_PROVIDERS } from '@home/components/ai/ai-tooltip';
import { Component, computed, effect, ElementRef, inject, NgZone, signal, untracked, ViewChild } from '@angular/core';
import { MatTooltip } from '@angular/material/tooltip';
import { MatDialog } from '@angular/material/dialog';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AiAssistantPanelService, AiComposedPrompt } from '@core/services/ai-assistant-panel.service';
import { AiChatsService } from '@core/services/ai-chats.service';
import { AiChatComponent } from '@home/components/ai/ai-chat.component';
import { readStored, writeStored } from '@core/local-storage/stored';
import { AiAssistantContextService } from '@home/components/ai/ai-assistant-context.service';

@Component({
  selector: 'tb-ai-assistant-panel',
  templateUrl: './ai-assistant-panel.component.html',
  styleUrls: ['./ai-assistant-panel.component.scss'],
  standalone: false,
  host: {
    '[class.open]': 'isOpen',
    '[class.suppressed]': 'panelService.suppressed()',
    '[class.restored]': 'panelService.restored()',
    '[attr.inert]': 'isOpen ? null : ""',
    '[class.split]': 'split()',
    '(transitionend)': 'onSlideEnd($event)',
    '(window:resize)': 'fit()',
    '(click)': 'onClick($event)',
    '(keydown.escape)': '$event.stopPropagation()'
  },
  providers: AI_TOOLTIP_PROVIDERS
})
export class AiAssistantPanelComponent {

  panelService = inject(AiAssistantPanelService);

  @ViewChild(AiChatComponent) chat: AiChatComponent;

  @ViewChild('gripTip', {read: MatTooltip}) gripTip: MatTooltip;

  private zone = inject(NgZone);

  private static readonly PAGE_REFLOW_MS = 50;

  private static readonly COMPOSE_DELAY_MS = 60;

  private static readonly CLOSE_PAST = 72;

  private static readonly SNAP_DEFAULT = 8;

  private static readonly SNAP_WIDEST = 12;

  private static readonly DOUBLE_AFTER_DRAG_MS = 500;

  private dragEndedAt = 0;

  resizing = signal(false);

  get isOpen() { return this.panelService.open(); }

  readonly defaultWidth = 364;

  readonly minWidth = 320;

  readonly maxWidth = 480;

  private static readonly SPLIT_MAX = 880;
  private static readonly SPLIT_MIN = 540;
  private static readonly PAGE_MIN = 560;
  private static readonly SHEET_MAX_WINDOW = 1100;

  width = signal(this.defaultWidth);

  room = signal(0);

  private appliedWidth = 0;

  splitWidth = computed(() => {
    const room = this.room();
    return Math.min(AiAssistantPanelComponent.SPLIT_MAX, Math.floor(room / 2), room - AiAssistantPanelComponent.PAGE_MIN);
  });

  splitAvailable = computed(() => this.room() > 0 && window.innerWidth > AiAssistantPanelComponent.SHEET_MAX_WINDOW
    && this.splitWidth() >= AiAssistantPanelComponent.SPLIT_MIN);

  split = computed(() => this.width() > this.maxWidth);

  private wanted = this.defaultWidth;

  private panelWidth = this.defaultWidth;

  chatId = signal<string | undefined>(undefined);

  private context = inject(AiAssistantContextService);

  clientContext = this.context.clientContext;

  welcome = this.context.welcome;

  private chats = inject(AiChatsService);
  private elementRef = inject(ElementRef<HTMLElement>);

  private static readonly WIDTH_KEY = 'tbAiPanelWidth';

  private static readonly APPLIED_WIDTH_KEY = 'tb-ai-panel-applied-width';

  private lastContextKey: string | null = null;

  private dockedEffect = effect(onCleanup => {
    const docked = this.panelService.open();
    document.documentElement.classList.toggle('tb-ai-docked', docked);
    onCleanup(() => document.documentElement.classList.remove('tb-ai-docked'));
  });

  private dialog = inject(MatDialog);

  private dialogOpen = signal(this.dialog.openDialogs.length > 0);

  private wide = signal(window.innerWidth > AiAssistantPanelComponent.SHEET_MAX_WINDOW);

  private hiddenBesideDialog = new Map<Element, {hidden: string | null; inert: boolean}>();

  private shownRoot: Element | null = null;

  private rootObserver: MutationObserver | null = null;

  private besideDialogEffect = effect(onCleanup => {
    if (!this.dialogOpen() || !this.panelService.open() || !this.wide()) {
      return;
    }
    const timer = setTimeout(() => this.showBesideDialog());
    onCleanup(() => {
      clearTimeout(timer);
      this.hideBesideDialog();
    });
  });

  private wasOpen = false;

  private openEffect = effect(() => {
    const open = this.panelService.open();
    const composed = this.panelService.composed();
    untracked(() => {
      const opened = open && !this.wasOpen;
      this.wasOpen = open;
      if (!open) {
        return;
      }
      if (opened) {
        this.fit();
      }
      if (composed) {
        this.startComposed(this.panelService.takeComposed(), opened);
      } else if (opened) {
        this.restoreChat();
      }
    });
  });

  private startComposed({text, send}: AiComposedPrompt, opened: boolean): void {
    if (send) {
      this.chat?.keepDraftForCompose();
      this.chatId.set(undefined);
      this.chats.load().subscribe();
      setTimeout(() => this.chat?.sendComposed(text), AiAssistantPanelComponent.COMPOSE_DELAY_MS);
      return;
    }
    if (!opened && this.chat) {
      this.chat.composeText(text);
      return;
    }
    this.chat?.keepDraftForCompose();
    this.chatId.set(undefined);
    this.chats.load().subscribe();
    setTimeout(() => this.chat?.composeText(text), AiAssistantPanelComponent.COMPOSE_DELAY_MS);
  }

  private restoreChat(): void {
    const carried = this.panelService.hasCarriedChat();
    if (!carried) {
      this.dropChatFromOtherContext();
    }
    this.chats.load().subscribe(() => {
      const shown = this.chatId();
      const chatId = carried ? this.panelService.takeCarriedChat() : undefined;
      if (chatId && this.chats.find(chatId)) {
        this.chatId.set(chatId);
      } else {
        this.selectLastChat();
      }
      if (shown && this.chatId() === shown) {
        this.chat?.reload();
      }
    });
  }

  private contextSwitchEffect = effect(() => {
    const key = this.panelService.contextKey();
    if (this.panelService.open() && this.lastContextKey !== null && key !== null && key !== this.lastContextKey) {
      untracked(() => {
        const carried = this.panelService.takeCarriedChat();
        if (carried && carried === this.chatId()) {
          return;
        }
        this.chatId.set(undefined);
        this.selectLastChat();
      });
    }
    this.lastContextKey = key;
  });

  constructor() {
    this.dialog.afterOpened.pipe(takeUntilDestroyed()).subscribe(ref => {
      this.dialogOpen.set(true);
      ref.beforeClosed().subscribe(() => {
        if (this.dialog.openDialogs.every(open => open === ref)) {
          this.liftInertBesideDialog();
        }
      });
    });
    this.dialog.afterAllClosed.pipe(takeUntilDestroyed()).subscribe(() => this.dialogOpen.set(false));
    let stored = 0;
    stored = Number(readStored(AiAssistantPanelComponent.WIDTH_KEY)) || 0;
    this.wanted = stored || this.defaultWidth;
    this.panelWidth = Math.min(this.wanted, this.maxWidth);
    let applied = 0;
    try {
      applied = Number(sessionStorage.getItem(AiAssistantPanelComponent.APPLIED_WIDTH_KEY)) || 0;
    } catch {
      applied = 0;
    }
    if (applied) {
      this.width.set(applied);
      document.documentElement.style.setProperty('--tb-ai-panel-w', applied + 'px');
    }
    setTimeout(() => this.fit());
  }

  private showBesideDialog(): void {
    let node: Element = this.elementRef.nativeElement;
    while (node.parentElement && node.parentElement !== document.body) {
      for (const sibling of Array.from(node.parentElement.children)) {
        if (sibling !== node && sibling.nodeName !== 'SCRIPT' && sibling.nodeName !== 'STYLE' && !this.hiddenBesideDialog.has(sibling)) {
          this.hiddenBesideDialog.set(sibling, {hidden: sibling.getAttribute('aria-hidden'), inert: sibling.hasAttribute('inert')});
          sibling.setAttribute('aria-hidden', 'true');
          sibling.setAttribute('inert', '');
        }
      }
      node = node.parentElement;
    }
    const root = node;
    const show = () => {
      if (root.getAttribute('aria-hidden') === 'true') {
        this.shownRoot = root;
        root.removeAttribute('aria-hidden');
      }
    };
    show();
    this.rootObserver = new MutationObserver(show);
    this.rootObserver.observe(root, {attributes: true, attributeFilter: ['aria-hidden']});
  }

  private liftInertBesideDialog(): void {
    this.hiddenBesideDialog.forEach(({inert}, element) => {
      if (!inert) {
        element.removeAttribute('inert');
      }
    });
  }

  private hideBesideDialog(): void {
    this.rootObserver?.disconnect();
    this.rootObserver = null;
    this.hiddenBesideDialog.forEach(({hidden, inert}, element) => {
      if (hidden === null) {
        element.removeAttribute('aria-hidden');
      } else {
        element.setAttribute('aria-hidden', hidden);
      }
      if (!inert) {
        element.removeAttribute('inert');
      }
    });
    this.hiddenBesideDialog.clear();
    if (this.shownRoot && this.dialog.openDialogs.length) {
      this.shownRoot.setAttribute('aria-hidden', 'true');
    }
    this.shownRoot = null;
  }

  fit(): void {
    this.wide.set(window.innerWidth > AiAssistantPanelComponent.SHEET_MAX_WINDOW);
    this.room.set(this.elementRef.nativeElement.parentElement?.clientWidth ?? window.innerWidth);
    // A closed panel takes no room: the width is applied again when it opens.
    if (this.isOpen) {
      this.show(this.wanted);
    }
  }

  toggleSplit(): void {
    if (this.split()) {
      this.setWidth(this.panelWidth, true);
    } else if (this.splitAvailable()) {
      this.panelWidth = this.width();
      this.setWidth(this.splitWidth(), true);
    }
  }

  onGripDouble(): void {
    if (performance.now() - this.dragEndedAt < AiAssistantPanelComponent.DOUBLE_AFTER_DRAG_MS) {
      return;
    }
    this.switchForm();
  }

  private switchForm(): void {
    if (this.split() || this.splitAvailable()) {
      this.toggleSplit();
    } else {
      this.setWidth(this.defaultWidth, true);
    }
  }

  private snap(width: number): number {
    const widest = this.widest();
    const splitMin = AiAssistantPanelComponent.SPLIT_MIN;
    let value = width;
    if (value > this.maxWidth && value < splitMin) {
      value = widest < splitMin || value < (this.maxWidth + splitMin) / 2 ? this.maxWidth : splitMin;
    }
    value = Math.min(widest, Math.max(this.minWidth, value));
    if (Math.abs(value - this.defaultWidth) <= AiAssistantPanelComponent.SNAP_DEFAULT) {
      return this.defaultWidth;
    }
    return widest >= splitMin && value >= widest - AiAssistantPanelComponent.SNAP_WIDEST ? widest : value;
  }

  private step(width: number, direction: number, size: number): number {
    let target = width + direction * size;
    if (direction > 0 && width <= this.maxWidth && target > this.maxWidth) {
      target = this.splitAvailable() ? AiAssistantPanelComponent.SPLIT_MIN : this.maxWidth;
    }
    if (direction < 0 && width >= AiAssistantPanelComponent.SPLIT_MIN && target < AiAssistantPanelComponent.SPLIT_MIN) {
      target = this.maxWidth;
    }
    return target;
  }

  private widest(): number {
    return this.splitAvailable() ? this.splitWidth() : Math.min(this.maxWidth, Math.max(this.minWidth, Math.round(this.room() / 2) || this.maxWidth));
  }

  private show(width: number): number {
    let value = Math.round(Math.min(this.widest(), Math.max(this.minWidth, width)));
    if (value > this.maxWidth && value < AiAssistantPanelComponent.SPLIT_MIN) {
      value = this.maxWidth;
    }
    if (this.width() === value && this.appliedWidth === value) {
      return value;
    }
    this.width.set(value);
    this.appliedWidth = value;
    document.documentElement.style.setProperty('--tb-ai-panel-w', value + 'px');
    try {
      sessionStorage.setItem(AiAssistantPanelComponent.APPLIED_WIDTH_KEY, String(value));
    } catch {
      return value;
    }
    return value;
  }

  setWidth(width: number, keep = false): void {
    this.room.set(this.elementRef.nativeElement.parentElement?.clientWidth ?? window.innerWidth);
    const value = this.show(width);
    if (keep) {
      this.wanted = value;
      if (value <= this.maxWidth) {
        this.panelWidth = value;
      }
      writeStored(AiAssistantPanelComponent.WIDTH_KEY, value === this.defaultWidth ? null : String(value));
    }
  }

  onGripKey(event: KeyboardEvent): void {
    if (event.key === 'Enter') {
      event.preventDefault();
      this.switchForm();
    } else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
      event.preventDefault();
      this.setWidth(this.step(this.width(), event.key === 'ArrowLeft' ? 1 : -1, event.shiftKey ? 64 : 16), true);
    } else if (event.key === 'Home' || event.key === 'End') {
      event.preventDefault();
      this.setWidth(event.key === 'Home' ? this.widest() : this.minWidth, true);
    }
  }

  startResize(event: PointerEvent): void {
    event.preventDefault();
    this.gripTip?.hide(0);
    this.resizing.set(true);
    const grip = event.target as HTMLElement;
    const host = this.elementRef.nativeElement as HTMLElement;
    const page = host.parentElement?.querySelector<HTMLElement>('.tb-site-main.openAiAssistant') ?? null;
    const pageFollows = !!page && parseFloat(getComputedStyle(page).marginRight) > 0;
    const startX = event.clientX;
    const startWidth = this.width();
    this.room.set(host.parentElement?.clientWidth ?? window.innerWidth);
    let current = startWidth;
    let closing = false;
    let frame = 0;
    let pageTimer: ReturnType<typeof setTimeout> | undefined;
    let pageAt = 0;
    const reflowPage = () => {
      pageTimer = undefined;
      pageAt = performance.now();
      if (pageFollows) {
        page.style.marginRight = current + 'px';
      }
    };
    const paint = () => {
      frame = 0;
      host.style.width = current + 'px';
      if (!pageTimer) {
        pageTimer = setTimeout(reflowPage, Math.max(0, AiAssistantPanelComponent.PAGE_REFLOW_MS - (performance.now() - pageAt)));
      }
    };
    grip.setPointerCapture(event.pointerId);
    grip.classList.add('dragging');
    document.body.classList.add('tb-ai-resizing');
    host.classList.add('resizing');
    this.zone.runOutsideAngular(() => {
      const move = (e: PointerEvent) => {
        const wanted = startWidth + (startX - e.clientX);
        const past = wanted < this.minWidth - AiAssistantPanelComponent.CLOSE_PAST;
        if (past !== closing) {
          closing = past;
          host.classList.toggle('closing', past);
          grip.classList.toggle('closing', past);
        }
        if (!past) {
          current = Math.round(this.snap(wanted));
        }
        if (!frame) {
          frame = requestAnimationFrame(paint);
        }
      };
      const up = () => {
        grip.removeEventListener('pointermove', move);
        grip.removeEventListener('pointerup', up);
        grip.removeEventListener('pointercancel', up);
        cancelAnimationFrame(frame);
        clearTimeout(pageTimer);
        document.body.classList.remove('tb-ai-resizing');
        host.classList.remove('closing', 'resizing');
        grip.classList.remove('dragging', 'closing');
        this.dragEndedAt = performance.now();
        host.style.width = '';
        if (page) {
          page.style.marginRight = '';
        }
        this.zone.run(() => {
          this.resizing.set(false);
          if (closing) {
            this.setWidth(startWidth);
            this.close();
            return;
          }
          this.setWidth(current, current !== startWidth);
        });
      };
      grip.addEventListener('pointermove', move);
      grip.addEventListener('pointerup', up);
      grip.addEventListener('pointercancel', up);
    });
  }

  close(): void {
    this.panelService.close();
  }

  onClick(event: MouseEvent): void {
    const chatId = this.chatId();
    const link = (event.target as HTMLElement | null)?.closest?.('a[href]') as HTMLAnchorElement | null;
    if (!chatId || !link || link.target === '_blank' || link.origin !== window.location.origin
      || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
      return;
    }
    this.panelService.carryChat(chatId);
  }

  onChatId(chatId: string | undefined): void {
    this.chatId.set(chatId);
    this.panelService.setLastChatId(chatId);
  }

  onSlideEnd(event: TransitionEvent): void {
    if (event.target !== this.elementRef.nativeElement || event.propertyName !== 'transform' || !this.isOpen) {
      return;
    }
    this.chat?.focus();
  }

  private dropChatFromOtherContext(): void {
    const chatId = this.chatId();
    if (chatId && chatId !== this.panelService.lastChatIdForContext()) {
      this.chatId.set(undefined);
    }
  }

  private selectLastChat(): void {
    if (this.chatId()) {
      return;
    }
    const carried = this.panelService.takeCarriedChat();
    if (carried && this.chats.find(carried)) {
      this.chatId.set(carried);
      return;
    }
    const lastId = this.panelService.lastChatIdForContext();
    if (lastId && this.chats.find(lastId)) {
      this.chatId.set(lastId);
    }
  }
}
