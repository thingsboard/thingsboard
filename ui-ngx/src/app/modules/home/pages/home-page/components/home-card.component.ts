// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
  afterNextRender,
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  input,
  output,
  signal,
  untracked,
  viewChild
} from '@angular/core';
import { Store } from '@ngrx/store';
import { ToastNotificationService } from '@core/services/toast-notification.service';
import { TranslateService } from '@ngx-translate/core';
import { AppState } from '@core/core.state';
import { ActionPreferencesUpdateHomeCards } from '@core/auth/auth.actions';
import { homeToast } from '@home/pages/home-page/home-list.models';
import { HomeCardDefinition } from '@home/pages/home-page/home-cards.models';
import { HomeSkeletonShape } from '@home/pages/home-page/components/home-skeleton.component';
import { HomeLoadService } from '@home/pages/home-page/home-load.service';
import { aiClockText } from '@home/components/ai/ai-text';

const READ_TIMEOUT_MS = 20_000;
const SHIMMER_AFTER_MS = 400;

@Component({
  selector: 'tb-home-card',
  template: `
    <section #section class="tb-home-card" [class.hideable]="hideable()" [attr.data-home-card]="card().id"
             [style.min-height.px]="minHeight()" [style.height.px]="keptHeight()" [style.box-sizing]="keptHeight() ? 'border-box' : null"
             [class.tb-landed]="landed()" [class.tb-refreshing]="refreshing()"
             [attr.aria-busy]="showSkeleton() || refreshing() ? 'true' : null" [attr.aria-label]="card().name | translate">
      <div class="tb-home-card-header" [class.expanded]="expanded()">
        <div class="tb-home-card-title-group">
          @if (card().link) {
            <a class="tb-home-card-title link" [routerLink]="card().link">
              <mat-icon class="tb-home-card-icon">{{ card().icon }}</mat-icon>
              <span>{{ card().name | translate }}</span>
              @if (count()) {
                <span class="tb-home-card-count">{{ count() | shortNumber }}</span>
              }
            </a>
          } @else {
            <span class="tb-home-card-title">
              <mat-icon class="tb-home-card-icon">{{ card().icon }}</mat-icon>
              <span>{{ card().name | translate }}</span>
              @if (countText()) {
                <span class="tb-home-card-count">{{ countText() }}</span>
              }
            </span>
          }
          <ng-content select="[homeCardTitleExtra]"></ng-content>
        </div>
        <div class="tb-home-card-actions">
          @if (hideable() && !expanded()) {
            <button mat-icon-button type="button" class="tb-home-card-hide"
                    [matTooltip]="'home.customize.hide' | translate: {name: (card().name | translate)}" matTooltipPosition="above"
                    [attr.aria-label]="'home.customize.hide' | translate: {name: (card().name | translate)}" (click)="hide()">
              <mat-icon>visibility_off</mat-icon>
            </button>
          }
          <ng-content select="[homeCardActions]"></ng-content>
        </div>
      </div>
      @if (showSkeleton()) {
        <tb-home-skeleton [shape]="skeleton()" [delay]="skeletonDelay()"></tb-home-skeleton>
      } @else if (showFailed()) {
        <div class="tb-home-load-failed" role="status">
          <span class="tb-home-load-failed-glyph" aria-hidden="true"><mat-icon>cloud_off</mat-icon></span>
          <div class="tb-home-load-failed-text">
            <span>{{ 'home.load.failed' | translate: {name: (card().name | translate)} }}</span>
            <button type="button" class="tb-home-load-retry" (click)="onRetry()">{{ 'home.load.retry' | translate }}</button>
          </div>
        </div>
      }
      <ng-content></ng-content>
      @if (showStale()) {
        <div class="tb-home-load-stale" role="status">
          <mat-icon aria-hidden="true">cloud_off</mat-icon>
          <span>{{ staleText() }}</span>
          <button type="button" class="tb-home-load-retry" (click)="onRetry()">{{ 'home.load.retry' | translate }}</button>
        </div>
      }
    </section>
  `,
  styleUrls: ['./home-card.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class HomeCardComponent {

  card = input.required<HomeCardDefinition>();

  hideable = input(false);

  expanded = input(false);

  count = input<number | null>(null);

  countText = input<string | null>(null);

  skeleton = input<HomeSkeletonShape | null>(null);

  reading = input(false);

  failed = input(false);

  hasData = input(true);

  readAt = input<number | null>(null);

  refreshing = input(false);

  keepHeight = input(true);

  footText = input<string | null>(null);

  retry = output<void>();

  private store = inject(Store<AppState>);
  private translate = inject(TranslateService);
  private toast = inject(ToastNotificationService);
  private load = inject(HomeLoadService);
  private section = viewChild<ElementRef<HTMLElement>>('section');

  private readonly timedOut = signal(false);
  private readonly readStart = signal(0);
  private readonly width = signal(0);
  private readonly skeletonShown = signal(false);
  readonly landed = signal(false);

  private readonly bad = computed(() => this.failed() || this.timedOut());

  readonly showSkeleton = computed(() => !!this.skeleton() && !this.hasData() && !this.bad());

  readonly showFailed = computed(() => !this.hasData() && this.bad());

  readonly showStale = computed(() => this.hasData() && this.bad() && (!!this.readAt() || !!this.footText()));

  readonly skeletonDelay = computed(() => Math.max(0, SHIMMER_AFTER_MS - (Date.now() - this.readStart())));

  readonly keptHeight = computed(() => this.showSkeleton() && this.width() ? this.load.height(this.card().id, this.width()) : null);

  readonly minHeight = computed(() => this.keptHeight() ? null : this.card().height ?? null);

  readonly staleText = computed(() => {
    const at = this.readAt();
    if (this.footText()) {
      return this.footText();
    }
    if (!at) {
      return '';
    }
    const lang = this.translate.currentLang;
    const time = aiClockText(at, lang);
    const date = new Date(at);
    if (date.toDateString() === new Date().toDateString()) {
      return this.translate.instant('home.load.stale-today', {time});
    }
    const day = date.toLocaleDateString(lang?.replace('_', '-'), {day: 'numeric', month: 'short'});
    return this.translate.instant('home.load.stale-date', {date: day, time});
  });

  private timer: ReturnType<typeof setTimeout> | null = null;

  constructor() {
    const destroyRef = inject(DestroyRef);
    effect(() => {
      const reading = this.reading();
      untracked(() => this.watchRead(reading));
    });
    effect(() => {
      const skeleton = this.showSkeleton();
      const hasData = this.hasData();
      untracked(() => {
        if (skeleton) {
          this.skeletonShown.set(true);
          this.landed.set(false);
        } else if (hasData && this.skeletonShown()) {
          this.skeletonShown.set(false);
          this.landed.set(true);
        }
      });
    });
    let observer: ResizeObserver | null = null;
    afterNextRender(() => {
      const element = this.section()?.nativeElement;
      if (!element) {
        return;
      }
      this.width.set(element.offsetWidth);
      observer = new ResizeObserver(() => {
        if (element.offsetWidth !== this.width()) {
          this.width.set(element.offsetWidth);
        }
        if (this.skeleton() && this.keepHeight() && !this.expanded() && this.hasData() && !this.reading() && !this.bad() && !this.refreshing()) {
          this.load.keepHeight(this.card().id, element.offsetWidth, element.offsetHeight);
        }
      });
      observer.observe(element);
    });
    destroyRef.onDestroy(() => {
      this.watchRead(false);
      observer?.disconnect();
    });
  }

  onRetry(): void {
    this.retry.emit();
    this.watchRead(true);
  }

  private watchRead(reading: boolean): void {
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    this.timedOut.set(false);
    if (reading) {
      this.readStart.set(Date.now());
      this.timer = setTimeout(() => this.timedOut.set(true), READ_TIMEOUT_MS);
    }
  }

  hide(): void {
    const id = this.card().id;
    const name = this.translate.instant(this.card().name);
    this.store.dispatch(new ActionPreferencesUpdateHomeCards({[id]: false}));
    this.toast.dispatchNotification(homeToast(this.translate.instant('home.customize.hidden', {name}), {
      label: this.translate.instant('home.customize.undo'),
      action: () => this.store.dispatch(new ActionPreferencesUpdateHomeCards({[id]: true}))
    }));
  }
}
