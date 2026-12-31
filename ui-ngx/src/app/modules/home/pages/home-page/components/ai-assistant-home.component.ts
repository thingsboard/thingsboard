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
  Renderer2,
  signal,
  untracked,
  ViewChild,
  ViewContainerRef
} from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { selectUserSettingsProperty } from '@core/auth/auth.selectors';
import { ActionPreferencesUpdateAiTour } from '@core/auth/auth.actions';
import { AiTourSettings, AiTourStep } from '@shared/models/user-settings.models';
import { TourService } from '@core/services/tour.service';
import { AiChatsService } from '@core/services/ai-chats.service';
import { AiSolutionsService } from '@core/services/ai-solutions.service';
import { escapeTourText, TourPopupRef, TourPopupService } from '@shared/components/tour/tour-popup.service';
import { Router } from '@angular/router';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { AiPromptMessage } from '@shared/models/ai-chat.models';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { AiPromptInputComponent } from '@home/components/ai/ai-prompt-input.component';

const OFFER_DELAY_MS = 900;

@Component({
  selector: 'tb-ai-assistant-home',
  template: `
    <div class="tb-ai-compose-row" [class.open]="composerFocused() || !!composerRef?.hasText()">
      <tb-ai-prompt-input #composerRef class="tb-ai-home-composer" [slim]="true"
                          (focusin)="composerFocused.set(true)" (focusout)="composerFocused.set(false)"
                          [placeholder]="'home.ai.placeholder' | translate"
                          (messageSent)="send($event)"></tb-ai-prompt-input>
      @if (hasChats()) {
        <a class="tb-ai-chats-btn" routerLink="/ai-assistant" [queryParams]="{chats: 'open'}"
           [attr.aria-label]="'home.ai.chats' | translate">
          <mat-icon aria-hidden="true">forum</mat-icon>
          <span class="tb-ai-chats-t">{{ 'home.ai.chats' | translate }}</span>
          <mat-icon class="tb-ai-chats-go" aria-hidden="true">chevron_right</mat-icon>
        </a>
      }
    </div>
  `,
  styleUrls: ['./ai-assistant-home.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AiAssistantHomeComponent {

  @ViewChild(AiPromptInputComponent) composer: AiPromptInputComponent;

  @ViewChild(AiPromptInputComponent, {read: ElementRef}) composerHost: ElementRef<HTMLElement>;

  readonly composerFocused = signal(false);

  private router = inject(Router);
  private panelService = inject(AiAssistantPanelService);
  private dialog = inject(MatDialog);
  private translate = inject(TranslateService);
  private store = inject(Store<AppState>);
  private tourService = inject(TourService);
  private chats = inject(AiChatsService);
  private solutions = inject(AiSolutionsService);

  readonly hasChats = computed(() => !this.chats.loaded() || !this.solutions.loaded()
    || this.chats.chats().length > 0 || this.solutions.solutions().length > 0);
  private tourPopup = inject(TourPopupService);
  private renderer = inject(Renderer2);
  private viewContainerRef = inject(ViewContainerRef);

  private offer: TourPopupRef | null = null;
  private offerTimer: ReturnType<typeof setTimeout> | null = null;
  private readonly viewReady = signal(false);
  private readonly aiTour = this.store.selectSignal(selectUserSettingsProperty('aiTour'));
  private readonly offerDue = computed(() => {
    const aiTour = this.aiTour() as AiTourSettings | undefined;
    return this.viewReady() && this.tourService.aiAvailable() && !this.tourService.active()
      && !!aiTour?.[AiTourStep.WELCOME] && !aiTour?.[AiTourStep.HOME];
  });

  constructor() {
    this.chats.ensureLoaded();
    this.solutions.ensureLoaded();
    inject(DestroyRef).onDestroy(() => {
      clearTimeout(this.offerTimer);
      this.offer?.close();
    });
    afterNextRender(() => {
      this.composerHost?.nativeElement.querySelector('textarea')?.setAttribute('aria-keyshortcuts', '/');
      this.viewReady.set(true);
    });
    // Offer Ask from Home once the welcome tour is over, also when it ends while Home is open. offerDue only notifies
    // when it turns true, so a hint skipped for an open dialog or a running chat waits for the next visit to Home.
    effect(() => {
      if (this.offerDue()) {
        untracked(() => this.scheduleOffer());
      }
    });
  }

  private scheduleOffer(): void {
    if (this.offer || this.offerTimer) {
      return;
    }
    this.chats.watchStatus();
    this.offerTimer = setTimeout(() => this.showOffer(), OFFER_DELAY_MS);
  }

  private showOffer(): void {
    this.offerTimer = null;
    const host = this.composerHost?.nativeElement;
    const target = host?.querySelector('.tb-ai-composer') ?? host;
    if (!target || this.seen(AiTourStep.HOME) || this.tourService.active() || this.dialog.openDialogs.length
      || untracked(this.chats.statusChats).some(chat => this.chats.levelOf(chat) === 'running')) {
      return;
    }
    const keyboard = matchMedia('(hover: hover) and (pointer: fine)').matches;
    this.offer = this.tourPopup.show({
      target,
      hostView: this.viewContainerRef,
      renderer: this.renderer,
      placement: ['bottom', 'top'],
      hint: true,
      title: this.translate.instant('home.ai.offer-title'),
      text: escapeTourText(this.translate.instant('home.ai.offer-text')),
      foot: keyboard ? escapeTourText(this.translate.instant('home.ai.offer-key', {key: '\u0000'})).replace('\u0000', '<kbd>/</kbd>') : null,
      nextLabel: this.translate.instant('home.ai.offer-action'),
      onNext: () => this.closeOffer(true),
      onClose: () => this.closeOffer(false),
      onEscape: () => this.closeOffer(false),
      onHidden: () => this.offer = null
    });
  }

  private closeOffer(ask: boolean): void {
    const offer = this.offer;
    this.offer = null;
    offer?.close();
    if (!this.seen(AiTourStep.HOME)) {
      this.store.dispatch(new ActionPreferencesUpdateAiTour({step: AiTourStep.HOME, seen: true}));
    }
    if (ask) {
      this.composer?.focus();
    }
  }

  private seen(step: AiTourStep): boolean {
    return !!(untracked(this.aiTour) as AiTourSettings | undefined)?.[step];
  }

  send(prompt: AiPromptMessage): void {
    this.panelService.handOff(prompt);
    this.router.navigate(['/ai-assistant'], {queryParams: {chats: 'closed'}});
  }
}
