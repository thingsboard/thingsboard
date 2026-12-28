// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { afterRenderEffect, ChangeDetectionStrategy, Component, computed, DestroyRef, effect, ElementRef, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslateService } from '@ngx-translate/core';
import { interval } from 'rxjs';
import { ChatLevel } from '@shared/models/ai-chat.models';
import { homeAgo, homeElapsed } from '@home/pages/home-page/home-list.models';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { readStored, writeStored } from '@core/local-storage/stored';
import { AiChatsService } from '@core/services/ai-chats.service';
import { AiSolutionsService } from '@core/services/ai-solutions.service';
import { AI_TOOLTIP_PROVIDERS } from '@home/components/ai/ai-tooltip';

interface WaitingItem {
  id: string;
  title: string;
  level: ChatLevel;
  tip: string;
  updatedTime?: number;
  recency: number;
  queryParams: {chatId?: string; solutionId?: string};
}

const SHOWN = 2;

const TICK_MS = 60_000;

@Component({
  selector: 'tb-waiting-ai-chats-home',
  template: `
    @if (!resolved()) {
      @if (reserved) {
        <div class="tb-ai-attn-block reserve" aria-hidden="true">
          <div class="tb-ai-attn-h">{{ 'home.ai.waiting' | translate }}</div>
          <div class="tb-ai-attn">
            @for (n of reservedPills; track n) {
              <span class="tb-chat-pill placeholder"><span class="tb-chat-pill-skeleton"></span></span>
            }
          </div>
        </div>
      }
    } @else if (waiting().length) {
      <div class="tb-ai-attn-block" [class.appear]="!reserved">
        <div class="tb-ai-attn-h" id="tb-ai-attn-h">{{ 'home.ai.waiting' | translate }}</div>
        <div class="tb-ai-attn" role="group" aria-labelledby="tb-ai-attn-h">
          @for (item of shown(); track item.id) {
            @let elapsed = elapsedOf(item);
            <a class="tb-chat-pill" routerLink="/ai-assistant" [queryParams]="item.queryParams"
               [matTooltip]="elapsed ? ('home.ai.waiting-tip' | translate: {tip: item.tip, ago: agoOf(item)}) : item.tip"
               matTooltipPosition="above">
              <span class="tb-ai-status-mark" [class]="item.level" aria-hidden="true"></span>
              <span class="tb-chat-pill-t">{{ item.title }}</span>
              @if (elapsed) {
                <span class="tb-chat-pill-m">{{ elapsed }}</span>
              }
            </a>
          }
        </div>
      </div>
    }
  `,
  styleUrls: ['./waiting-ai-chats-home.component.scss'],
  standalone: false,
  changeDetection: ChangeDetectionStrategy.OnPush,
  providers: AI_TOOLTIP_PROVIDERS
})
export class WaitingAIChatsHomeComponent {

  readonly chats = inject(AiChatsService);

  private readonly translate = inject(TranslateService);

  private readonly now = signal(Date.now());

  private readonly solutions = inject(AiSolutionsService);

  readonly resolved = computed(() => this.chats.statusResolved() && this.solutions.loaded());

  readonly waiting = computed<WaitingItem[]>(() => [
    ...this.chats.statusChats().filter(chat => this.chats.needsAttention(chat)).map(chat => ({
      id: chat.id,
      title: chat.title || this.translate.instant('ai-assistant.new-chat'),
      level: this.chats.levelOf(chat),
      tip: this.chats.tipOf(chat),
      updatedTime: chat.updatedTime,
      recency: chat.updatedTime ?? chat.createdTime ?? 0,
      queryParams: {chatId: chat.id}
    })),
    ...this.solutions.attention().map(solution => ({
      id: solution.id,
      title: this.solutions.titleOf(solution),
      level: this.solutions.levelOf(solution),
      tip: this.solutions.tipOf(solution),
      updatedTime: solution.updatedTime,
      recency: solution.updatedTime ?? solution.createdTime ?? 0,
      queryParams: {solutionId: solution.id}
    }))
  ].sort((a, b) => (a.level === 'error' ? 0 : 1) - (b.level === 'error' ? 0 : 1) || b.recency - a.recency));

  readonly shown = computed(() => this.waiting().slice(0, SHOWN));

  private readonly shownKey = `tb-home-waiting-chats:${getCurrentAuthUser(inject(Store<AppState>))?.userId}`;

  readonly reserved = this.readShown();

  readonly reservedPills = Array.from({length: this.reserved}, (_, i) => i);

  constructor() {
    this.chats.watchStatus();
    this.solutions.ensureLoaded();
    interval(TICK_MS).pipe(takeUntilDestroyed()).subscribe(() => this.now.set(Date.now()));
    const host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    const markCut = () => host.querySelectorAll<HTMLElement>('.tb-chat-pill-t').forEach(title =>
      title.classList.toggle('cut', title.scrollWidth > title.clientWidth + 1));
    const resize = new ResizeObserver(markCut);
    resize.observe(host);
    inject(DestroyRef).onDestroy(() => resize.disconnect());
    afterRenderEffect(() => {
      this.shown();
      markCut();
    });
    effect(() => {
      if (this.resolved()) {
        this.writeShown(this.shown().length);
      }
    });
  }

  elapsedOf(item: WaitingItem): string | null {
    return item.updatedTime ? homeElapsed(this.translate, Math.max(0, this.now() - item.updatedTime)) : null;
  }

  agoOf(item: WaitingItem): string {
    return homeAgo(this.translate, Math.max(0, this.now() - item.updatedTime));
  }

  private readShown(): number {
    return Math.min(SHOWN, Math.max(0, Number(readStored(this.shownKey)) || 0));
  }

  private writeShown(count: number): void {
    writeStored(this.shownKey, String(count));
  }
}
