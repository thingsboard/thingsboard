// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { AI_TOOLTIP_PROVIDERS } from '@home/components/ai/ai-tooltip';
import { TourService } from '@core/services/tour.service';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { AiChatService } from '@core/http/ai-chat.service';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  HostListener,
  inject,
  OnDestroy,
  OnInit,
  signal,
  untracked,
  ViewChild
} from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { forkJoin, of } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { DomSanitizer } from '@angular/platform-browser';
import { TranslateService } from '@ngx-translate/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { AiChatsService } from '@core/services/ai-chats.service';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { aiServiceUnreachable, aiToast } from '@home/components/ai/ai-toast.models';
import { isNotEmptyStr, parseHttpErrorMessage } from '@core/utils';
import { ChatInfo, ChatLevel } from '@shared/models/ai-chat.models';
import { DAY, WEEK } from '@shared/models/time/time.models';
import { AiChatComponent } from '@home/components/ai/ai-chat.component';
import { AiSolutionsService } from '@core/services/ai-solutions.service';
import { NEW_SOLUTION_ID, SolutionInfo } from '@shared/models/solution-creator.models';
import { SolutionChatComponent } from '@home/components/ai/solution/solution-chat.component';

export interface AiRailRow {
  id: string;
  title: string;
  createdTime: number;
  activeTime: number;
  pinned: boolean;
  pinnedTime?: number;
  prompt?: string;
  prompts?: string[];
  chat?: ChatInfo;
  solution?: SolutionInfo;
}

export interface AiChatsGroup {
  label: string;
  chats: AiRailRow[];
}

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tb-ai-assistant',
  templateUrl: './ai-assistant.component.html',
  styleUrls: ['./ai-assistant.component.scss'],
  standalone: false,
  host: {
    'data-ai': '',
    '[class.rail-open]': 'railOpen()'
  },
  providers: AI_TOOLTIP_PROVIDERS
})
export class AiAssistantComponent implements OnInit, OnDestroy {

  private static readonly RAIL_OPEN_KEY = 'tbAiAssistantRailOpen';
  private static readonly NARROW_WIDTH = 900;
  private static readonly REFRESH_MS = 20000;
  private static readonly SERVICE_RETRY_MS = 5000;

  @ViewChild(AiChatComponent) chat: AiChatComponent;
  @ViewChild(SolutionChatComponent) solutionChat: SolutionChatComponent;
  @ViewChild('searchInput') searchInput: ElementRef<HTMLInputElement>;
  @ViewChild('chatList') chatList: ElementRef<HTMLElement>;

  readonly toastTarget = 'aiAssistantPage';

  readonly newSolutionId = NEW_SOLUTION_ID;

  readonly shortcutModifier = /Mac|iPhone|iPad/.test(navigator.platform) ? '⌘' : 'Ctrl ';

  railOpen = signal<boolean>(this.initialRailOpen());

  query = signal<string>('');

  renamingId = signal<string | null>(null);

  chatId = signal<string | undefined>(undefined);

  solutionId = signal<string | undefined>(undefined);

  getStarted = signal(false);

  cli = signal(false);

  chatsFailed = signal<{reason: string | null} | null>(null);

  reloading = signal(false);

  aiChats = inject(AiChatsService);

  private aiChat = inject(AiChatService);

  aiSolutions = inject(AiSolutionsService);

  rows = computed<AiRailRow[]>(() => [
    ...this.aiChats.chats().map(chat => ({
      id: chat.id, title: chat.title, createdTime: chat.createdTime, activeTime: Math.max(chat.updatedTime ?? 0, chat.createdTime),
      pinned: !!chat.pinned, pinnedTime: chat.pinnedTime, prompt: chat.prompt, prompts: chat.prompts, chat
    })),
    ...this.aiSolutions.solutions().map(solution => ({
      id: solution.id, title: this.aiSolutions.titleOf(solution), createdTime: solution.createdTime ?? 0,
      activeTime: Math.max(solution.updatedTime ?? 0, solution.createdTime ?? 0), pinned: !!solution.pinned, solution
    }))
  ].sort((a, b) => b.activeTime - a.activeTime));

  groups = computed<AiChatsGroup[]>(() => {
    const query = this.query().trim().toLowerCase();
    const chats = this.rows();
    if (query) {
      const found = chats.filter(chat => (chat.title ?? '').toLowerCase().includes(query) || !!this.promptWith(chat, query));
      return found.length
        ? [{label: this.translate.instant('ai-assistant.chats-found', {count: found.length}), chats: found}]
        : [];
    }
    const now = new Date();
    const today = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
    const groups: AiChatsGroup[] = [
      {label: this.translate.instant('ai-assistant.pinned'), chats: []},
      {label: this.translate.instant('ai-assistant.today'), chats: []},
      {label: this.translate.instant('ai-assistant.yesterday'), chats: []},
      {label: this.translate.instant('ai-assistant.last-7-days'), chats: []},
      {label: this.translate.instant('ai-assistant.older'), chats: []}
    ];
    for (const chat of chats) {
      const index = chat.pinned ? 0 : chat.activeTime >= today ? 1 : chat.activeTime >= today - DAY ? 2 : chat.activeTime >= today - WEEK ? 3 : 4;
      groups[index].chats.push(chat);
    }
    const worstFirst = (row: AiRailRow) =>
      AiAssistantComponent.attentionRank(row.chat ? this.aiChats.levelOf(row.chat, true) : this.aiSolutions.levelOf(row.solution));
    groups.forEach(group => group.chats.sort((a, b) => worstFirst(a) - worstFirst(b) || b.activeTime - a.activeTime));
    groups[0].chats.sort((a, b) => (b.pinnedTime ?? b.createdTime) - (a.pinnedTime ?? a.createdTime));
    return groups.filter(group => group.chats.length);
  });

  waiting = computed<AiRailRow[]>(() => {
    return this.rows()
      .filter(row => this.needsAttention(row))
      .sort((a, b) => AiAssistantComponent.attentionRank(this.levelOf(a)) - AiAssistantComponent.attentionRank(this.levelOf(b))
        || b.activeTime - a.activeTime);
  });

  waitItem = computed<{count: number; tip: string; label: string} | null>(() => {
    const waiting = this.waiting();
    if (!waiting.length || (waiting.length === 1 && this.isActive(waiting[0]))) {
      return null;
    }
    if (waiting.length === 1) {
      const title = waiting[0].title || this.translate.instant('ai-assistant.new-chat');
      return {
        count: 1,
        tip: this.translate.instant('ai-assistant.waiting-one-tip', {title, status: this.tipOf(waiting[0])}),
        label: this.translate.instant('ai-assistant.waiting-one', {title})
      };
    }
    const text = this.translate.instant('ai-assistant.waiting-many', {count: waiting.length});
    return {count: waiting.length, tip: text, label: text};
  });

  private translate = inject(TranslateService);
  private store = inject(Store<AppState>);
  private sanitizer = inject(DomSanitizer);
  private router = inject(Router);
  private route = inject(ActivatedRoute);

  private panelService = inject(AiAssistantPanelService);

  private tourService = inject(TourService);

  touring = computed(() => this.tourService.active());

  readonly tourRows: {group: string; rows: {title: string; level?: 'needs'; solution?: boolean}[]}[] = [
    {group: 'ai-assistant.today', rows: [
      {title: 'ai-assistant.tour-rows.cold-room', level: 'needs'},
      {title: 'ai-assistant.tour-rows.meter-jump'},
      {title: 'ai-assistant.tour-rows.store-freezers', solution: true}
    ]},
    {group: 'ai-assistant.yesterday', rows: [
      {title: 'ai-assistant.tour-rows.modbus'},
      {title: 'ai-assistant.tour-rows.door-open'}
    ]}
  ];

  private initialSelection = (() => {
    const params = this.route.snapshot.queryParamMap;
    const solutionId = params.get('solutionId');
    if (solutionId) {
      this.solutionId.set(solutionId);
    } else if (params.get('chatId')) {
      this.chatId.set(params.get('chatId'));
    } else if (params.get('cli') === 'true') {
      this.cli.set(true);
    } else if (params.get('getStarted') === 'true') {
      this.getStarted.set(true);
    }
    return true;
  })();
  private host = inject<ElementRef<HTMLElement>>(ElementRef);

  private browsing = false;

  private pendingEdit: string | null = null;

  private ready = signal(false);
  serviceDown = signal(false);
  private serviceRetry: ReturnType<typeof setInterval>;
  private probing = false;

  private urlEffect = effect(() => {
    const chatId = this.chatId() ?? null;
    const solutionId = this.solutionId() ?? null;
    const cli = this.cli() && !chatId && !solutionId ? 'true' : null;
    const getStarted = this.getStarted() && !cli && !chatId && !solutionId ? 'true' : null;
    const params = this.route.snapshot.queryParamMap;
    if ((params.get('chatId') !== chatId || params.get('solutionId') !== solutionId || params.get('getStarted') !== getStarted
      || params.get('cli') !== cli) && this.ready()) {
      const browsing = this.browsing;
      this.browsing = false;
      this.router.navigate([], {
        relativeTo: this.route,
        queryParams: {chatId, solutionId, getStarted, cli},
        queryParamsHandling: 'merge',
        replaceUrl: !browsing
      });
    }
  });

  private composeEffect = effect(() => {
    const composed = this.panelService.composed();
    if (composed && this.ready() && this.panelService.suppressed()) {
      untracked(() => {
        const {text, send} = this.panelService.takeComposed();
        this.chat?.keepDraftForCompose();
        this.newChat();
        setTimeout(() => send ? this.chat?.sendComposed(text) : this.chat?.composeText(text));
      });
    }
  });

  private listEdgesEffect = effect(() => {
    this.groups();
    setTimeout(() => this.listEdges());
  });

  listEdges(): void {
    const list = this.chatList?.nativeElement;
    if (!list) {
      return;
    }
    list.classList.toggle('scrolled', list.scrollTop > 1);
    list.classList.toggle('more', list.scrollTop + list.clientHeight < list.scrollHeight - 1);
  }

  private leaveGetStarted = effect(() => {
    if (this.chatId() || this.solutionId()) {
      untracked(() => {
        this.getStarted.set(false);
        this.cli.set(false);
      });
    }
  });

  private urlSubscription = this.route.queryParamMap.pipe(takeUntilDestroyed()).subscribe(params => {
    if (this.ready()) {
      this.openFromUrl(params.get('chatId'), params.get('solutionId'), undefined, params.get('getStarted') === 'true', params.get('cli') === 'true');
    }
  });

  private refreshTimer = setInterval(() => {
    if (!document.hidden) {
      this.aiChats.refresh().subscribe({error: () => {}});
    }
  }, AiAssistantComponent.REFRESH_MS);

  ngOnDestroy(): void {
    clearInterval(this.refreshTimer);
    clearInterval(this.serviceRetry);
  }

  ngOnInit(): void {
    this.chatsFailed.set(null);
    forkJoin([
      this.aiSolutions.load().pipe(catchError(err => {
        this.loadFailed(err);
        return of([]);
      })),
      this.aiChats.load()
    ]).subscribe({
      next: ([, chats]) => {
        const params = this.route.snapshot.queryParamMap;
        const handOff = this.panelService.takeHandOff();
        const first = !handOff && !this.panelService.composed() && !params.get('chatId') && !params.get('solutionId') && !chats.length;
        this.openFromUrl(params.get('chatId'), params.get('solutionId'), chats, first || params.get('getStarted') === 'true',
          params.get('cli') === 'true');
        this.ready.set(true);
        if (params.get('focus') === 'composer') {
          this.landOnComposer();
        }
        if (params.get('chats') === 'closed') {
          this.landFolded();
        } else if (params.get('chats') === 'open') {
          this.landOpen();
        }
        if (handOff) {
          this.newChat();
          setTimeout(() => this.chat?.sendMsgFromUser(handOff));
        }
      },
      error: err => {
        this.ready.set(true);
        this.loadFailed(err);
      }
    });
  }

  reloadChats(): void {
    if (this.reloading()) {
      return;
    }
    this.reloading.set(true);
    this.chatsFailed.set(null);
    forkJoin([
      this.aiSolutions.load().pipe(catchError(err => {
        this.chatsFailed.set({reason: this.reasonOf(err)});
        return of([]);
      })),
      this.aiChats.load()
    ]).subscribe({
      next: () => this.reloading.set(false),
      error: err => {
        this.reloading.set(false);
        this.chatsFailed.set({reason: this.reasonOf(err)});
      }
    });
  }

  private loadFailed(error: any): void {
    if (!aiServiceUnreachable(error)) {
      this.chatsFailed.set({reason: this.reasonOf(error)});
      return;
    }
    if (this.serviceDown()) {
      return;
    }
    this.serviceDown.set(true);
    this.chatsFailed.set({reason: null});
    clearInterval(this.serviceRetry);
    this.serviceRetry = setInterval(() => {
      if (document.hidden || this.probing) {
        return;
      }
      this.probing = true;
      forkJoin([this.aiSolutions.load(), this.aiChats.refresh()]).subscribe({
        next: () => {
          this.probing = false;
          clearInterval(this.serviceRetry);
          this.serviceDown.set(false);
          this.chatsFailed.set(null);
        },
        error: probeError => {
          this.probing = false;
          if (!aiServiceUnreachable(probeError)) {
            clearInterval(this.serviceRetry);
            this.serviceDown.set(false);
            this.chatsFailed.set({reason: this.reasonOf(probeError)});
          }
        }
      });
    }, AiAssistantComponent.SERVICE_RETRY_MS);
  }

  @HostListener('document:keydown', ['$event'])
  onDocumentKeydown(event: KeyboardEvent): void {
    if ((event.metaKey || event.ctrlKey) && !event.altKey && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      this.openSearch();
    }
  }

  toggleRail(): void {
    this.setRailOpen(!this.railOpen());
  }

  openSearch(): void {
    this.setRailOpen(true);
    setTimeout(() => this.searchInput?.nativeElement.focus());
  }

  onSearchKeydown(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      event.preventDefault();
      if (this.query()) {
        this.query.set('');
      } else {
        (event.target as HTMLInputElement).blur();
      }
    }
  }

  onChatClick(event: MouseEvent): void {
    if (event.target === event.currentTarget) {
      this.settleRail();
    }
  }

  private carryOnLink = (() => {
    const host = this.host.nativeElement;
    const listener = (event: MouseEvent) => {
      const chatId = this.chatId();
      const link = (event.target as HTMLElement | null)?.closest?.('a[href]') as HTMLAnchorElement | null;
      if (!chatId || this.solutionId() || !link || !link.closest('.ai-canvas') || link.target === '_blank' || link.getAttribute('href')?.startsWith('#')
        || link.origin !== window.location.origin || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey
        || link.pathname === '/ai-assistant' || link.pathname.startsWith('/ai-assistant/')) {
        return;
      }
      this.panelService.carryChatToPage(chatId);
    };
    host.addEventListener('click', listener, true);
    inject(DestroyRef).onDestroy(() => host.removeEventListener('click', listener, true));
    return true;
  })();

  marked(text: string | undefined): {text: string; hit: boolean}[] {
    const value = text ?? '';
    const query = this.query().trim();
    const at = query ? value.toLowerCase().indexOf(query.toLowerCase()) : -1;
    return at < 0 ? [{text: value, hit: false}] : [
      {text: value.slice(0, at), hit: false},
      {text: value.slice(at, at + query.length), hit: true},
      {text: value.slice(at + query.length), hit: false}
    ].filter(part => part.text);
  }

  snippetOf(row: AiRailRow): {text: string; hit: boolean}[] | null {
    const query = this.query().trim().toLowerCase();
    const prompt = query ? this.promptWith(row, query) ?? '' : '';
    const at = prompt.toLowerCase().indexOf(query);
    if (!query || (row.title ?? '').toLowerCase().includes(query) || at < 0) {
      return null;
    }
    let start = Math.max(0, at - 18);
    const space = prompt.indexOf(' ', start);
    if (start && space > -1 && space < at) {
      start = space + 1;
    }
    return [
      {text: (start ? '…' : '') + prompt.slice(start, at), hit: false},
      {text: prompt.slice(at, at + query.length), hit: true},
      {text: prompt.slice(at + query.length, at + query.length + 40), hit: false}
    ].filter(part => part.text);
  }

  private promptWith(row: AiRailRow, query: string): string | undefined {
    const prompts = row.prompts?.length ? row.prompts : row.prompt ? [row.prompt] : [];
    return prompts.find(prompt => prompt.toLowerCase().includes(query));
  }

  runAgain(chat: ChatInfo): void {
    const start = (prompt: string | undefined) => {
      if (!prompt?.trim()) {
        return;
      }
      this.newChat();
      setTimeout(() => this.chat?.ask(prompt.trim()));
    };
    if (chat.prompt) {
      start(chat.prompt);
      return;
    }
    this.aiChat.getChatMessages(chat.id, {ignoreLoading: true}).subscribe({
      next: messages => start((messages.find(message => message.from === 'USER') as {content?: string} | undefined)?.content),
      error: err => this.showErrorMessage(err, 'run-again')
    });
  }

  newChat(): void {
    this.settleRail();
    this.browsing = !!this.chatId() || !!this.solutionId() || this.getStarted() || this.cli();
    this.solutionId.set(undefined);
    this.chatId.set(undefined);
    this.getStarted.set(false);
    this.cli.set(false);
    setTimeout(() => this.chat?.focus());
  }

  openGetStarted(): void {
    this.settleRail();
    this.browsing = !!this.chatId() || !!this.solutionId() || !this.getStarted() || this.cli();
    this.solutionId.set(undefined);
    this.chatId.set(undefined);
    this.cli.set(false);
    this.getStarted.set(true);
  }

  openCli(): void {
    if (this.cli()) {
      this.openGetStarted();
      return;
    }
    this.settleRail();
    this.browsing = true;
    this.solutionId.set(undefined);
    this.chatId.set(undefined);
    this.getStarted.set(false);
    this.cli.set(true);
  }

  takeTour(): void {
    this.tourService.playAssistantTour();
  }

  newSolution(): void {
    this.settleRail();
    this.openSolution(NEW_SOLUTION_ID);
  }

  selectRow(row: AiRailRow): void {
    if (row.solution) {
      this.settleRail();
      this.openSolution(row.solution.id);
    } else if (row.chat) {
      this.selectChat(row.chat);
    }
  }

  isActive(row: AiRailRow): boolean {
    return row.solution ? row.id === this.solutionId() : row.id === this.chatId() && !this.solutionId();
  }

  editDesign(solution: SolutionInfo): void {
    if (this.solutionId() === solution.id && this.solutionChat) {
      this.solutionChat.editDesign();
      return;
    }
    this.pendingEdit = solution.id;
    this.openSolution(solution.id);
  }

  onSolutionLoaded(solutionId: string): void {
    if (this.pendingEdit === solutionId) {
      this.pendingEdit = null;
      this.solutionChat?.editDesign();
    }
  }

  uninstallSolution(solution: SolutionInfo): void {
    this.aiSolutions.confirmAndUninstall(solution).subscribe({
      next: info => {
        if (info && this.solutionId() === solution.id) {
          this.solutionChat?.updatedSolution(info);
        }
      },
      error: err => this.showErrorMessage(err, 'uninstall-solution')
    });
  }

  deleteSolution(solution: SolutionInfo): void {
    this.aiSolutions.confirmAndDelete(solution).subscribe({
      next: deleted => {
        if (deleted && this.solutionId() === solution.id) {
          this.solutionId.set(undefined);
        }
      },
      error: err => this.showErrorMessage(err, 'delete-solution')
    });
  }

  private openSolution(solutionId: string): void {
    this.browsing = solutionId !== this.solutionId() || this.cli();
    this.cli.set(false);
    this.chatId.set(undefined);
    this.solutionId.set(solutionId);
  }

  levelOf(row: AiRailRow): ChatLevel | null {
    return row.chat ? this.aiChats.levelOf(row.chat) : this.aiSolutions.levelOf(row.solution, this.isActive(row));
  }

  tipOf(row: AiRailRow): string {
    return row.chat ? this.aiChats.tipOf(row.chat) : this.aiSolutions.tipOf(row.solution, this.isActive(row));
  }

  needsAttention(row: AiRailRow): boolean {
    const level = this.levelOf(row);
    return level === 'needs' || level === 'error' || level === 'nodata';
  }

  canRunAgain(chat: ChatInfo): boolean {
    const level = this.aiChats.levelOf(chat, true);
    return !level || level === 'error';
  }

  private static attentionRank(level: string | null | undefined): number {
    switch (level) {
      case 'error':
        return 0;
      case 'nodata':
        return 1;
      case 'needs':
        return 2;
      default:
        return 3;
    }
  }

  togglePinnedSolution(solution: SolutionInfo): void {
    this.aiSolutions.setPinned(solution, !solution.pinned).subscribe({error: err => this.showErrorMessage(err, 'pin-solution')});
  }

  openWaiting(): void {
    const waiting = this.waiting();
    if (waiting.length === 1) {
      this.selectRow(waiting[0]);
      return;
    }
    this.setRailOpen(true);
    setTimeout(() => this.host.nativeElement.querySelector('.ai-row.attn')?.scrollIntoView({block: 'nearest'}));
  }

  selectChat(chat: ChatInfo): void {
    this.settleRail();
    this.browsing = chat.id !== this.chatId() || !!this.solutionId() || this.cli();
    this.solutionId.set(undefined);
    this.cli.set(false);
    this.chatId.set(chat.id);
  }

  startRename(chat: {id: string}): void {
    this.setRailOpen(true);
    this.renamingId.set(chat.id);
    setTimeout(() => {
      const input = this.host.nativeElement.querySelector<HTMLInputElement>('.ai-rename');
      input?.focus();
      input?.select();
    });
  }

  onRenameKeydown(event: KeyboardEvent): void {
    if (event.isComposing) {
      return;
    }
    if (event.key === 'Enter') {
      (event.target as HTMLInputElement).blur();
    } else if (event.key === 'Escape') {
      this.renamingId.set(null);
    }
  }

  finishRename(row: AiRailRow, value: string): void {
    if (this.renamingId() !== row.id) {
      return;
    }
    this.renamingId.set(null);
    const title = value.trim();
    if (!title || title === row.title) {
      return;
    }
    if (row.solution) {
      this.aiSolutions.rename(row.solution, title).subscribe({
        next: info => {
          if (this.solutionId() === row.id) {
            this.solutionChat?.updatedSolution(info);
          }
        },
        error: err => this.showErrorMessage(err, 'rename-solution')
      });
    } else {
      this.aiChats.rename(row.id, title).subscribe({error: err => this.showErrorMessage(err, 'rename-chat')});
    }
  }

  togglePinned(chat: ChatInfo): void {
    this.aiChats.setPinned(chat.id, !chat.pinned).subscribe({error: err => this.showErrorMessage(err, 'pin-chat')});
  }

  deleteChat(chat: ChatInfo): void {
    this.aiChats.confirmAndDelete(chat).subscribe({error: err => this.showErrorMessage(err, 'delete-chat')});
  }

  private openFromUrl(chatId: string | null, solutionId: string | null, chats = this.aiChats.chats(), getStarted = false, cli = false): void {
    const knownSolution = !solutionId || solutionId === NEW_SOLUTION_ID || !this.aiSolutions.loaded() || !!this.aiSolutions.find(solutionId);
    if (!knownSolution) {
      this.router.navigate([], {
        relativeTo: this.route,
        queryParams: {chatId: null, solutionId: NEW_SOLUTION_ID},
        queryParamsHandling: 'merge',
        replaceUrl: true
      });
      return;
    }
    const nextSolution = solutionId || undefined;
    if (nextSolution !== this.solutionId()) {
      this.solutionId.set(nextSolution);
    }
    const known = !nextSolution && !!chatId && chats.some(chat => chat.id === chatId);
    const unread = !nextSolution && !!chatId && (this.serviceDown() || !!this.chatsFailed());
    const next = known || unread ? chatId : undefined;
    if (next !== this.chatId()) {
      this.chatId.set(next);
    }
    const showCli = cli && !nextSolution && !next;
    this.cli.set(showCli);
    this.getStarted.set(getStarted && !showCli && !nextSolution && !next);
  }

  private landOpen(): void {
    this.setRailOpen(true);
    this.router.navigate([], {relativeTo: this.route, queryParams: {chats: null}, queryParamsHandling: 'merge', replaceUrl: true});
  }

  private landFolded(): void {
    this.railOpen.set(false);
    this.router.navigate([], {relativeTo: this.route, queryParams: {chats: null}, queryParamsHandling: 'merge', replaceUrl: true});
  }

  private landOnComposer(): void {
    this.railOpen.set(false);
    this.router.navigate([], {relativeTo: this.route, queryParams: {focus: null}, queryParamsHandling: 'merge', replaceUrl: true});
    if (matchMedia('(hover: hover) and (pointer: fine)').matches) {
      setTimeout(() => {
        const field = this.host.nativeElement.querySelector<HTMLTextAreaElement>('.tb-ai-composer textarea');
        field?.focus({preventScroll: true});
        field?.scrollIntoView({block: 'nearest'});
      }, 300);
    }
  }

  private setRailOpen(open: boolean): void {
    this.railOpen.set(open);
    try {
      sessionStorage.setItem(AiAssistantComponent.RAIL_OPEN_KEY, open ? '1' : '0');
    } catch {
      return;
    }
  }

  private settleRail(): void {
    if (this.railOpen() && window.innerWidth < AiAssistantComponent.NARROW_WIDTH) {
      this.setRailOpen(false);
    }
  }

  private initialRailOpen(): boolean {
    try {
      const stored = sessionStorage.getItem(AiAssistantComponent.RAIL_OPEN_KEY);
      return stored === null ? window.innerWidth >= AiAssistantComponent.NARROW_WIDTH : stored === '1';
    } catch {
      return true;
    }
  }

  private reasonOf(error: any): string | null {
    if (!error || error.status === 0) {
      return null;
    }
    const responseType = isNotEmptyStr(error?.error) ? 'text' : undefined;
    return parseHttpErrorMessage(error, this.translate, responseType, this.sanitizer).message || null;
  }

  private showErrorMessage(error: any, action?: string): void {
    const reason = this.reasonOf(error);
    const message = reason ?? (action ? this.translate.instant('ai-assistant.action-failed.' + action) : this.translate.instant('ai-assistant.notice.again-connection'));
    this.store.dispatch(new ActionNotificationShow(aiToast(message, 'error', this.toastTarget)));
  }
}
