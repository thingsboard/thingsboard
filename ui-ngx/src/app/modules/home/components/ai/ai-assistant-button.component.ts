// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import {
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
  viewChild,
  ViewContainerRef
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, NavigationStart, Router } from '@angular/router';
import { filter } from 'rxjs/operators';
import { TranslateService } from '@ngx-translate/core';
import { AiChatsService } from '@core/services/ai-chats.service';
import { ChatLevel } from '@shared/models/ai-chat.models';
import { MatDialog } from '@angular/material/dialog';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { getCurrentAuthState, selectAiTourStepSeen } from '@core/auth/auth.selectors';
import { ActionPreferencesUpdateAiTour } from '@core/auth/auth.actions';
import { AiTourStep } from '@shared/models/user-settings.models';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { DashboardReportService } from '@core/http/dashboard-report.service';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { escapeTourText, TourPopupRef, TourPopupService } from '@shared/components/tour/tour-popup.service';
import { TourService } from '@core/services/tour.service';
import { AiAssistantContextService } from '@home/components/ai/ai-assistant-context.service';
import { AiSlashService } from '@core/services/ai-slash.service';
import { AiMarkCue } from '@home/components/ai/ai-mark.component';

const INTRO_DELAY_MS = 900;

const intro: { owner: AiAssistantButtonComponent | null } = {owner: null};

@Component({
  selector: 'tb-ai-assistant-button',
  template: `
    @if (available() && !panelService.open() && !panelService.suppressed()) {
      @let status = cue();
      <button #aiButton tb-ai-mark class="tb-ai-assistant-button" [cue]="markCue()"
              [working]="status?.level === 'running'" [glow]="introOpen()"
              tb-popover [tbAiTip]="buttonTip" [tbPopoverTrigger]="introOpen() ? null : 'hover'"
              [attr.aria-label]="status ? ('ai-assistant.ai-assistant-cue' | translate: {cue: status.tip}) : ('ai-assistant.ai-assistant' | translate)"
              aria-keyshortcuts="/"
              (click)="toggle($event)">
      </button>
      <ng-template #buttonTip>
        <div class="tb-ai-tip-body tip-mini">
          <div class="tip-keyrow">
            <span>{{ status ? ('ai-assistant.ai-assistant-cue' | translate: {cue: status.tip}) : ('ai-assistant.ai-assistant' | translate) }}</span>
            <span class="tip-caps"><kbd>/</kbd></span>
          </div>
        </div>
      </ng-template>
    }
  `,
  styles: [`
    :host {
      display: contents;
    }
  `],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush
})
export class AiAssistantButtonComponent {

  panelService = inject(AiAssistantPanelService);

  private store = inject(Store<AppState>);

  private readonly authState = getCurrentAuthState(this.store);

  private userPermissions = inject(UserPermissionsService);

  private reportService = inject(DashboardReportService);

  readonly available = computed(() => !this.reportService.reportView && this.userPermissions.aiAvailable());

  private dialog = inject(MatDialog);

  private chats = inject(AiChatsService);

  private translate = inject(TranslateService);

  private context = inject(AiAssistantContextService);

  private tourPopup = inject(TourPopupService);

  private tourService = inject(TourService);

  private renderer = inject(Renderer2);

  private viewContainerRef = inject(ViewContainerRef);

  private buttonRef = viewChild('aiButton', {read: ElementRef<HTMLElement>});

  private introSeen = toSignal(this.store.select(selectAiTourStepSeen(AiTourStep.AI_BUTTON)), {initialValue: true});

  private welcomeSeen = toSignal(this.store.select(selectAiTourStepSeen(AiTourStep.WELCOME)), {initialValue: false});

  readonly introOpen = signal(false);

  private wasOpen = false;

  private focusOnReturn = false;

  private closedEffect = effect(() => {
    const open = this.panelService.open();
    untracked(() => {
      this.focusOnReturn = !open && this.wasOpen;
      this.wasOpen = open;
    });
  });

  private returnFocusEffect = effect(() => {
    const button = this.buttonRef()?.nativeElement as HTMLElement | undefined;
    if (!button || !untracked(() => this.focusOnReturn)) {
      return;
    }
    this.focusOnReturn = false;
    setTimeout(() => {
      const active = document.activeElement;
      if (button.isConnected && button.offsetParent && (!active || active === document.body || active.closest('tb-ai-assistant-panel'))) {
        button.focus({preventScroll: true});
      }
    });
  });

  private introPopup: TourPopupRef | null = null;

  private introTimer: ReturnType<typeof setTimeout> | null = null;

  readonly cue = computed<{level: ChatLevel; tip: string} | null>(() => {
    const chats = this.chats.statusChats();
    const chatId = this.panelService.pageChatId();
    const chat = chatId ? chats.find(item => item.id === chatId) : undefined;
    const level = chat ? this.chats.levelOf(chat) : null;
    if (level === 'needs' || level === 'error' || level === 'running') {
      return {level, tip: this.translate.instant('ai-assistant.status-' + level)};
    }
    if (this.chats.menuCountInView()) {
      return null;
    }
    const attention = chats.filter(item => this.chats.needsAttention(item));
    if (!attention.length) {
      return null;
    }
    return {
      level: attention.some(item => this.chats.levelOf(item) === 'needs') ? 'needs' : 'error',
      tip: attention.length === 1
        ? this.translate.instant('ai-assistant.waiting-one-tip',
          {title: attention[0].title || this.translate.instant('ai-assistant.new-chat'), status: this.chats.tipOf(attention[0])})
        : this.translate.instant('ai-assistant.waiting-many', {count: attention.length})
    };
  });

  readonly markCue = computed<AiMarkCue | null>(() => {
    const level = this.cue()?.level;
    return level === 'needs' || level === 'error' ? level : null;
  });

  private introWanted = computed(() => this.available() && this.welcomeSeen() && !this.tourService.active() && !this.introSeen() && this.cue()?.level !== 'running' && !this.panelService.open()
    && !this.panelService.suppressed() && !!this.buttonRef());

  private introEffect = effect(() => {
    const wanted = this.introWanted();
    untracked(() => {
      this.clearIntroTimer();
      if (wanted && !this.introOpen()) {
        this.introTimer = setTimeout(() => this.showIntro(), INTRO_DELAY_MS);
      } else if (!wanted && this.introOpen()) {
        this.hideIntro();
      }
    });
  });

  private statusWatch = effect(() => {
    if (this.available()) {
      untracked(() => this.chats.watchStatus());
    }
  });

  constructor() {
    inject(Router).events.pipe(
      filter(event => event instanceof NavigationStart || event instanceof NavigationEnd),
      takeUntilDestroyed()
    ).subscribe(event => {
      this.clearIntroTimer();
      if (event instanceof NavigationStart) {
        this.hideIntro();
      } else if (this.introWanted()) {
        this.introTimer = setTimeout(() => this.showIntro(), INTRO_DELAY_MS);
      }
    });
    const removeOpener = inject(AiSlashService).setOpener({
      canOpen: () => this.available() && !this.panelService.open() && !this.panelService.suppressed(),
      open: () => this.openChat()
    });
    inject(DestroyRef).onDestroy(() => {
      removeOpener();
      this.clearIntroTimer();
      this.hideIntro();
    });
  }

  toggle($event: Event): void {
    $event.stopPropagation();
    this.openChat();
  }

  private openChat(): void {
    if (this.introOpen()) {
      this.closeIntro();
    }
    this.panelService.openPanel();
  }

  private showIntro(): void {
    this.introTimer = null;
    const trigger: HTMLElement | undefined = this.buttonRef()?.nativeElement;
    if (!this.introWanted() || !trigger || intro.owner || this.dialog.openDialogs.length || !this.visible(trigger)) {
      return;
    }
    intro.owner = this;
    const welcome = this.context.welcome();
    const lead = this.translate.instant(`ai-assistant.intro.lead-${welcome.place}`);
    const keyboard = matchMedia('(hover: hover) and (pointer: fine)').matches;
    const foot = keyboard ? escapeTourText(this.translate.instant('ai-assistant.intro.key-to-ask', {key: '\u0000'})).replace('\u0000', '<kbd>/</kbd>') : null;
    this.introOpen.set(true);
    this.introPopup = this.tourPopup.show({
      target: trigger,
      hostView: this.viewContainerRef,
      renderer: this.renderer,
      placement: ['bottomRight', 'bottom', 'bottomLeft'],
      title: welcome.title || this.translate.instant('ai-assistant.panel-title'),
      text: escapeTourText(lead),
      foot,
      nextLabel: this.translate.instant('ai-assistant.intro.open-chat'),
      onClose: () => this.closeIntro(),
      onEscape: () => this.closeIntro(),
      onNext: () => this.openChat(),
      onHidden: () => {
        if (this.introOpen()) {
          this.introPopup = null;
          this.hideIntro();
        }
      }
    });
  }

  private closeIntro(): void {
    this.hideIntro();
    if (!this.introSeen()) {
      this.store.dispatch(new ActionPreferencesUpdateAiTour({step: AiTourStep.AI_BUTTON, seen: true}));
    }
  }

  private hideIntro(): void {
    if (intro.owner === this) {
      intro.owner = null;
    }
    this.introOpen.set(false);
    const popup = this.introPopup;
    this.introPopup = null;
    popup?.close();
  }

  private clearIntroTimer(): void {
    if (this.introTimer) {
      clearTimeout(this.introTimer);
      this.introTimer = null;
    }
  }

  private visible(element: HTMLElement): boolean {
    const rect = element.getBoundingClientRect();
    return rect.width > 0 && rect.height > 0 && (element.checkVisibility?.({visibilityProperty: true}) ?? element.offsetParent !== null);
  }
}
