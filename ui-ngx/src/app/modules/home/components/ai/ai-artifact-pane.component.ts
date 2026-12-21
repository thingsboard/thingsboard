// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { readStored, writeStored } from '@core/local-storage/stored';
import { AfterViewInit, Component, DestroyRef, ElementRef, EventEmitter, inject, input, Output, signal, ViewChild } from '@angular/core';

const PANE_MIN = 360;
const CHAT_MIN = 340;
const WIDTH_KEY = 'tbSolutionPaneWidth';
const PANE_EXIT_MS = 160;
const NARROW_PANE = 600;
const ESCAPE_OWNERS = ['mat-mdc-dialog-container', 'mat-mdc-menu-panel', 'mat-mdc-select-panel', 'mat-mdc-autocomplete-panel']
  .map(owner => '.cdk-overlay-container .' + owner).join(', ');

@Component({
  selector: 'tb-ai-artifact-pane',
  templateUrl: './ai-artifact-pane.component.html',
  standalone: false,
  host: {
    class: 'art-pane',
    '[class.scrolled]': 'scrolled()',
    '[class.more]': 'more()',
    '[class.art-out]': 'leaving()',
    '[style.flex-basis]': 'width() ? width() + "px" : null',
    '(keydown.escape)': 'onEscape($event)',
    '(document:keydown.escape)': 'onDocumentEscape($event)'
  }
})
export class AiArtifactPaneComponent implements AfterViewInit {

  dark = input(false);

  @Output() closed = new EventEmitter<void>();

  @ViewChild('body', {static: true}) body: ElementRef<HTMLElement>;

  width = signal<number | null>(AiArtifactPaneComponent.storedWidth());
  scrolled = signal(false);
  more = signal(false);
  leaving = signal(false);
  narrow = signal(false);

  private host = inject(ElementRef<HTMLElement>);
  private destroyRef = inject(DestroyRef);

  ngAfterViewInit(): void {
    setTimeout(() => this.refreshEdges(), 50);
    const element = this.host.nativeElement as HTMLElement;
    if (typeof ResizeObserver === 'function') {
      const observer = new ResizeObserver(() => this.narrow.set(element.getBoundingClientRect().width < NARROW_PANE));
      observer.observe(element);
      this.destroyRef.onDestroy(() => observer.disconnect());
    }
    const columns = (this.host.nativeElement as HTMLElement).parentElement;
    columns?.addEventListener('keydown', this.onColumnsEscape);
    this.destroyRef.onDestroy(() => columns?.removeEventListener('keydown', this.onColumnsEscape));
  }

  refreshEdges(): void {
    const body = this.body?.nativeElement;
    if (body) {
      this.scrolled.set(body.scrollTop > 0);
      this.more.set(body.scrollTop + body.clientHeight < body.scrollHeight - 1);
    }
  }

  close(): void {
    if (this.leaving()) {
      return;
    }
    this.leaving.set(true);
    const calm = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    setTimeout(() => {
      this.leaving.set(false);
      this.closed.emit();
    }, calm ? 0 : PANE_EXIT_MS);
  }

  onEscape(event: Event): void {
    if (event.defaultPrevented) {
      return;
    }
    event.stopPropagation();
    this.close();
  }

  onDocumentEscape(event: KeyboardEvent): void {
    if (event.target === document.body || event.target === document.documentElement) {
      this.closeOnEscape(event);
    }
  }

  private onColumnsEscape = (event: KeyboardEvent): void => {
    if (event.key === 'Escape' && !(this.host.nativeElement as HTMLElement).contains(event.target as Node)) {
      this.closeOnEscape(event);
    }
  };

  private closeOnEscape(event: KeyboardEvent): void {
    if (event.defaultPrevented || document.querySelector(ESCAPE_OWNERS)) {
      return;
    }
    this.close();
  }

  startResize(event: PointerEvent): void {
    event.preventDefault();
    const edge = event.target as HTMLElement;
    const pane = this.host.nativeElement as HTMLElement;
    const cols = pane.parentElement;
    if (!cols) {
      return;
    }
    const startX = event.clientX;
    const startWidth = pane.getBoundingClientRect().width;
    const max = cols.getBoundingClientRect().width - CHAT_MIN;
    edge.setPointerCapture(event.pointerId);
    edge.classList.add('held');
    let closing = false;
    const move = (e: PointerEvent) => {
      const width = startWidth + (startX - e.clientX);
      closing = width < PANE_MIN - 72;
      pane.classList.toggle('closing', closing);
      this.width.set(Math.round(Math.min(max, Math.max(PANE_MIN, width))));
    };
    const up = () => {
      edge.removeEventListener('pointermove', move);
      edge.removeEventListener('pointerup', up);
      edge.removeEventListener('pointercancel', up);
      edge.classList.remove('held');
      pane.classList.remove('closing');
      if (closing) {
        this.width.set(startWidth);
        this.closed.emit();
      } else {
        this.storeWidth();
      }
    };
    edge.addEventListener('pointermove', move);
    edge.addEventListener('pointerup', up);
    edge.addEventListener('pointercancel', up);
  }

  resetWidth(): void {
    this.width.set(null);
    this.storeWidth();
  }

  onEdgeKey(event: KeyboardEvent): void {
    if (event.key === 'Enter') {
      this.resetWidth();
      return;
    }
    const pane = this.host.nativeElement as HTMLElement;
    const cols = pane.parentElement;
    if (!cols) {
      return;
    }
    const max = cols.getBoundingClientRect().width - CHAT_MIN;
    let width: number;
    if (event.key === 'Home') {
      width = max;
    } else if (event.key === 'End') {
      width = PANE_MIN;
    } else if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
      const step = event.shiftKey ? 64 : 16;
      width = pane.getBoundingClientRect().width + (event.key === 'ArrowLeft' ? step : -step);
    } else {
      return;
    }
    event.preventDefault();
    this.width.set(Math.round(Math.min(max, Math.max(PANE_MIN, width))));
    this.storeWidth();
  }

  private static storedWidth(): number | null {
    return Number(readStored(WIDTH_KEY)) || null;
  }

  private storeWidth(): void {
    const width = this.width();
    writeStored(WIDTH_KEY, width ? String(width) : null);
  }
}
