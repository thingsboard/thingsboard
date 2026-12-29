// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { escapeHtml } from '@core/utils';
import { AI_TOOLTIP_PROVIDERS } from '@home/components/ai/ai-tooltip';
import { AI_NARROW_HEAD_WIDTH } from '@home/components/ai/ai-breakpoints';
import { aiCreditsLimitOf, AiCreditsLimitType, watchAiCredits } from '@home/components/ai/ai-credits.models';
import { TelemetryWebsocketService } from '@core/ws/telemetry-websocket.service';
import { ApiUsageStateValue } from '@shared/models/api-usage.models';
import { aiClientOs, aiPageView, isAiTitledView } from '@shared/models/ai-chat.models';
import { getDefaultTimezone } from '@shared/models/time/time.models';
import {
  ChangeDetectionStrategy,
  Component,
  computed,
  DestroyRef,
  effect,
  ElementRef,
  inject,
  input,
  model,
  NgZone,
  OnDestroy,
  OnInit,
  output,
  signal,
  untracked,
  ViewChild,
  viewChild
} from '@angular/core';
import { Router } from '@angular/router';
import { DomSanitizer } from '@angular/platform-browser';
import { TranslateService } from '@ngx-translate/core';
import { Store } from '@ngrx/store';
import { HttpErrorResponse } from '@angular/common/http';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EMPTY, Observable, of, Subject, throwError, timer } from 'rxjs';
import { catchError, concatMap, finalize, retry, switchMap, takeUntil, tap } from 'rxjs/operators';
import { AppState } from '@core/core.state';
import { AiChatService } from '@core/http/ai-chat.service';
import { AiChatsService } from '@core/services/ai-chats.service';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { AiWidgetCheckService } from '@home/components/ai/ai-widget-check.service';
import { aiParse } from '@home/components/ai/ai-action-detail.models';
import { WhiteLabelingService } from '@core/http/white-labeling.service';
import { CustomMenuService } from '@core/http/custom-menu.service';
import { UserService } from '@core/http/user.service';
import { UnitService } from '@core/services/unit.service';
import { AuthService } from '@core/auth/auth.service';
import { ActionAuthUpdateUserDetails } from '@core/auth/auth.actions';
import { ActionSettingsChangeLanguage } from '@core/settings/settings.actions';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { environment as env } from '@env/environment';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import {
  AI_SERVICE_SEND_FAILURE_KEYS,
  aiServiceFailureNotice,
  aiServiceFailureOf,
  aiServiceSendStillKey,
  aiServiceUnreachable,
  aiToast
} from '@home/components/ai/ai-toast.models';
import { AiServiceStatusService } from '@home/components/ai/ai-service-status.service';
import { isNotEmptyStr, parseHttpErrorMessage } from '@core/utils';
import { aiChatNameOf } from '@home/components/ai/ai-text';
import { ActionChatMessage, AiStartedFrom, ApprovalChatMessage, ChatMessage, GeneralChatMessage } from '@shared/models/solution-creator.models';
import {
  AiAssistantPromptExample,
  AiChatClientContext,
  AiPlatformLimit,
  AiLinesQuote,
  AiNotice,
  AiPromptMessage,
  aiQuoteText,
  ChatInfo,
  ChatLevel,
  ApprovalResult,
  ChatEvent,
  SendChatMessageRequest,
  ToolApprovalResult,
  AiAction,
  ToolExecutionRequestedEvent,
  ToolExecutionResult,
  ToolFinished,
  ToolStarted
} from '@shared/models/ai-chat.models';
import { aiActionText, aiActionWords, aiQuestionsOf, AiPlanStep, AiSpinKind, AiWorkMoment, AiWorkState, aiTurnPrompts, isHiddenAiAction, isKitCardTool, ASK_USER_TOOL, HAND_OVER_TOOL } from '@home/components/ai/ai-action.models';
import { aiHandOverProgress } from '@home/components/ai/ai-hand-over.component';
import { AiPlanRun } from '@home/components/ai/ai-plan.component';
import { AiFile, aiFileMark, aiFileName, aiFileOf, downloadAiFile, downloadAiFileAsPng, WRITE_FILE_TOOL } from '@home/components/ai/ai-file.models';
import { AiFileBodyComponent, AiFileMarks, AiFileSaver } from '@home/components/ai/ai-file-body.component';
import { ClipboardService } from 'ngx-clipboard';
import { AiChatMessagesComponent, AnswerRatingEvent, AnswerReportEvent } from '@home/components/ai/ai-chat-messages.component';
import { EntityId } from '@shared/models/id/entity-id';
import { EntityType } from '@shared/models/entity-type.models';
import { AiAssistantViewType, AiRunAgain, ChatWait } from '@shared/models/ai-chat.models';
import { aiReviewHead } from '@home/components/ai/ai-approval-card.component';
import { AiChatTitleComponent } from '@home/components/ai/ai-chat-title.component';
import { readStored, writeStored } from '@core/local-storage/stored';
import { AiAnswerFeedback, aiRateAnswer, aiReportAnswer, aiTrackLogScroll } from '@home/components/ai/ai-chat-session';
import { AiPromptInputComponent } from '@home/components/ai/ai-prompt-input.component';
import { AiDictationService } from '@core/services/ai-dictation.service';

const PROGRESS_TOOLS = new Set(['wait_agent_operation']);

export type AiChatVariant = 'page' | 'panel';

interface AiGetStartedExample {
  key: string;
  icon: string;
  file?: boolean;
}

interface AiRefusal {
  undo: () => void;
  rerun?: boolean;
}

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tb-ai-chat',
  templateUrl: './ai-chat.component.html',
  styleUrls: ['./ai-chat.component.scss'],
  standalone: false,
  host: {
    'data-ai': '',
    'class': 'tb-ai-chat',
    '[class.split]': 'split() && docked()',
    '[class.v-page]': '!docked()',
    '[class.v-panel]': 'docked()'
  },
  providers: AI_TOOLTIP_PROVIDERS
})
export class AiChatComponent implements OnInit, OnDestroy {

  private static readonly RESUME_ATTEMPTS = 60;
  private static readonly RESUME_DELAY_MS = 2000;
  private static readonly RESUME_MAX_DELAY_MS = 10000;
  private static readonly STREAM_PAUSE_MS = 3000;
  private static readonly NOTICE_MS = 6000;
  private static readonly UNAVAILABLE_REASON = 'UNAVAILABLE';
  private static readonly MENU_CHATS = 4;

  private static readonly NEW_CHAT_TITLE = 'New chat';

  @ViewChild(AiPromptInputComponent) promptInput: AiPromptInputComponent;
  @ViewChild(AiChatTitleComponent) titleRef: AiChatTitleComponent;

  chatId = model<string | undefined>(undefined);

  variant = input<AiChatVariant>('page');

  clientContext = input<AiChatClientContext | undefined>(undefined);

  toastTarget = input<string>('aiChat');

  fullscreenEnabled = input<boolean>(true);

  prompts = input<AiAssistantPromptExample[]>([]);

  startTitle = input<string>();

  startLine = input<string>();

  startPlaceholder = input<string>();

  startSuggestion = input<string | null>(null);

  closed = output<void>();

  split = input(false);

  splitAvailable = input(false);

  splitToggle = output<void>();

  newSolution = output<void>();

  openCli = output<void>();

  getStarted = input(false);

  takeTour = output<void>();

  showGetStarted = computed(() => this.variant() === 'page' && this.getStarted() && !this.chatId());

  readonly examples: AiGetStartedExample[] = [
    {key: 'mqtt', icon: 'memory'},
    {key: 'things-stack', icon: 'input'},
    {key: 'modbus', icon: 'lan'},
    {key: 'datasheet', icon: 'attach_file', file: true}
  ];

  otherChats = computed<{label: string; chats: ChatInfo[]}[]>(() => {
    const others = this.chats.chats()
      .filter(chat => chat.id !== this.chatId())
      .sort((a, b) => (b.updatedTime ?? b.createdTime) - (a.updatedTime ?? a.createdTime));
    const startedHere = new Set(this.panelService.chatsStartedHere());
    const here = others.filter(chat => startedHere.has(chat.id)).slice(0, AiChatComponent.MENU_CHATS - 1);
    const recent = others.filter(chat => !startedHere.has(chat.id)).slice(0, Math.max(1, AiChatComponent.MENU_CHATS - here.length));
    return [
      ...(here.length ? [{label: 'ai-assistant.on-this-page', chats: here}] : []),
      ...(recent.length ? [{label: 'ai-assistant.recent-chats', chats: recent}] : [])
    ];
  });

  headNarrow = signal(false);

  shownTitle = computed(() => {
    const title = this.chat()?.title;
    if (title && title !== AiChatComponent.NEW_CHAT_TITLE) {
      return title;
    }
    const first = this.messages().find(message => message.from === 'USER') as GeneralChatMessage | undefined;
    return typeof first?.content === 'string' && first.content.trim() ? aiChatNameOf(first.content) : title;
  });

  fullscreen = signal<boolean>(false);

  docked = computed(() => this.variant() === 'panel' && !this.fullscreen());

  readonly markdownStyles = [
    '.tb-markdown-view p, .tb-markdown-view h2, .tb-markdown-view h3, .tb-markdown-view h4, .tb-markdown-view h5, ' +
    '.tb-markdown-view h6, .tb-markdown-view div.code-wrapper {padding-left: 0 !important;} ' +
    '.tb-markdown-view ol, .tb-markdown-view ul {padding-left: 24px; padding-inline-start: 24px; padding-right: 0;}'
  ];

  messages = signal<ChatMessage[]>([]);

  loading = signal<boolean>(false);

  private arrivedPending = signal<string | null>(null);

  private arrivedEffect = effect(() => {
    const pending = this.arrivedPending();
    if (pending && !this.loading() && !this.waitingApproval()) {
      untracked(() => {
        if (pending !== this.chatId()) {
          this.arrivedPending.set(null);
        } else if (this.runAgain('arrived')) {
          this.arrivedPending.set(null);
        }
      });
    }
  });

  historyLoading = signal(false);
  planStarting = signal(false);

  completedExecutions = signal<Record<string, ToolExecutionResult>>({});
  toolDurations = signal<Record<string, number>>({});

  chat = computed(() => {
    const id = this.chatId();
    return id ? this.chats.chats().find(chat => chat.id === id) : undefined;
  });

  newChatAutoApprove = signal<boolean>(false);

  private static readonly FILE_WRAP_KEY = 'tbAiFileWrap';

  private static readonly UNLISTED_KEY = 'tbAiUnlistedFiles:';

  shownFile = signal<AiFile | null>(null);

  fileOpen = signal(false);

  private fileChat: string | undefined;

  fileWrap = signal(AiChatComponent.storedFileWrap());

  fileCopied = signal(false);

  fileTheme = signal<'dark' | 'light'>(AiChatComponent.stored('tbAiFileTheme') === 'light' ? 'light' : 'dark');

  fileWhitespace = signal(AiChatComponent.stored('tbAiFileWhitespace') === 'true');

  fileMarks = signal<AiFileMarks | null>(null);

  composerQuote = signal<AiLinesQuote | null>(null);

  fileBody = viewChild(AiFileBodyComponent);

  private composerBox = viewChild<ElementRef<HTMLElement>>('composer');

  private composerHeight = effect(onCleanup => {
    const box = this.composerBox()?.nativeElement;
    const body = box?.parentElement;
    if (!box || !body || typeof ResizeObserver === 'undefined') {
      return;
    }
    const observer = new ResizeObserver(() => {
      const field = box.querySelector<HTMLElement>('.composer-field') ?? box;
      body.style.setProperty('--k-composer-h', Math.round(box.getBoundingClientRect().bottom - field.getBoundingClientRect().top) + 'px');
    });
    observer.observe(box);
    onCleanup(() => observer.disconnect());
  });

  private chatArea = viewChild<ElementRef<HTMLElement>>('chatArea');

  private chatLog = viewChild(AiChatMessagesComponent, {read: ElementRef});

  private composer = viewChild<ElementRef<HTMLElement>>('composer');

  private logSizeEffect = effect(onCleanup => {
    const area = this.chatArea()?.nativeElement;
    const log = this.chatLog()?.nativeElement;
    const composer = this.composer()?.nativeElement;
    if (!area) {
      return;
    }
    let composerHeight = composer?.offsetHeight ?? 0;
    const observer = new ResizeObserver(() => {
      const height = composer?.offsetHeight ?? 0;
      if (height > composerHeight && untracked(this.atEnd)) {
        area.scrollTop = area.scrollHeight;
      }
      composerHeight = height;
      this.onLogScroll(area);
    });
    observer.observe(area);
    if (log) {
      observer.observe(log);
    }
    if (composer) {
      observer.observe(composer);
    }
    onCleanup(() => observer.disconnect());
  });

  unlisted = signal<ReadonlySet<string>>(new Set());

  unlisting = signal<string | null>(null);

  chatFiles = computed(() => {
    const files = new Map<string, {file: AiFile; running: boolean}>();
    this.messages().forEach(message => {
      if (message.from === 'ACTION' && message.data.tool === WRITE_FILE_TOOL) {
        const file = aiFileOf(message.data.executionId, message.data.arguments, !!message.data.edited);
        if (file) {
          files.set(file.name, {file, running: message.data.status === 'RUNNING'});
        }
      }
    });
    const hidden = this.unlisted();
    return [...files.values()].filter(entry => !hidden.has(entry.file.name));
  });

  readonly fileMark = aiFileMark;

  readonly fileName = aiFileName;

  readonly fileSaver: AiFileSaver = content => this.saveFile(content);

  private static stored(key: string): string | null {
    return readStored(key);
  }

  private static store(key: string, value: string): void {
    writeStored(key, value);
  }

  fileDark(file: AiFile): boolean {
    return this.fileCode(file) && this.fileTheme() === 'dark';
  }

  fileCode(file: AiFile): boolean {
    return !file.previewed || !!this.fileBody()?.editing();
  }

  setFileTheme(theme: 'dark' | 'light'): void {
    this.fileTheme.set(theme);
    AiChatComponent.store('tbAiFileTheme', theme);
  }

  toggleFileWhitespace(): void {
    this.fileWhitespace.update(value => !value);
    AiChatComponent.store('tbAiFileWhitespace', String(this.fileWhitespace()));
  }

  markedText(file: AiFile): string {
    const marks = this.fileMarks();
    return marks ? file.content.replace(/\n$/, '').split('\n').slice(marks.from - 1, marks.to).join('\n') : '';
  }

  copyMarked(file: AiFile): void {
    if (this.clipboard.copyFromContent(this.markedText(file))) {
      this.markedCopied.set(true);
      clearTimeout(this.markedCopiedTimer);
      this.markedCopiedTimer = setTimeout(() => this.markedCopied.set(false), 1500);
    }
  }

  private markedCopiedTimer: ReturnType<typeof setTimeout>;

  askAboutMarks(file: AiFile): void {
    const marks = this.fileMarks();
    if (!marks) {
      return;
    }
    this.composerQuote.set({name: file.name, icon: file.icon, lang: file.lang === 'text' ? '' : file.lang, from: marks.from, to: marks.to,
      text: this.markedText(file)});
    this.fileMarks.set(null);
    if (this.docked()) {
      this.fileOpen.set(false);
    }
    setTimeout(() => this.promptInput?.focus());
  }

  private fileCopiedTimer: ReturnType<typeof setTimeout>;

  private static storedFileWrap(): boolean {
    return readStored(AiChatComponent.FILE_WRAP_KEY) === 'true';
  }

  autoApprove = computed(() => this.chatId() ? !!this.chat()?.autoApprove : this.newChatAutoApprove());

  denyReasons = signal<Record<string, string>>({});
  approvedByReply = signal<ReadonlySet<string>>(new Set());

  stopping = signal<boolean>(false);
  private stoppingWait = false;
  private readonly planRunMessages = new WeakSet<ChatMessage>();

  work = signal<AiWorkState | undefined>(undefined);

  streamPaused = signal(false);

  private streamPauseTimer: ReturnType<typeof setTimeout>;

  private reconnectPending = false;

  private reloadAfterTurn: string | null = null;

  readonly tasks = ['connect-device', 'build-dashboard', 'set-up-alarm'];

  scrolled = signal(false);

  private atEnd = signal(true);

  private newTurns = signal(0);

  notice = signal<AiNotice | null>(null);

  private static readonly SEND_RETRY_NOTICES = new Set(['service-unavailable', 'reconnect-failed', ...AI_SERVICE_SEND_FAILURE_KEYS]);

  readonly sendingAgain = computed(() => this.notice()?.key === 'sending-again');

  private sendTry = false;

  private readonly serviceStatus = inject(AiServiceStatusService);

  private serviceDown = this.serviceStatus.down;

  private wasServiceDown = false;

  private serviceWatch = effect(() => {
    const down = this.serviceDown();
    untracked(() => {
      if (down) {
        this.wasServiceDown = true;
        this.setNotice('warn', 'wifi_off', 'service-unavailable');
      } else if (this.wasServiceDown) {
        this.wasServiceDown = false;
        this.setNotice('info', 'wifi', 'service-back', AiChatComponent.NOTICE_MS);
        this.dictation.refresh();
        if (this.historyFailed() !== false) {
          this.retryHistory();
        }
      }
    });
  });

  creditsOut = signal<AiCreditsLimitType | null>(null);

  limitOut = signal<AiPlatformLimit | null>(null);

  private freshChatId: string | null = null;

  private noticeTimer: ReturnType<typeof setTimeout>;

  private seenMessages = 0;

  pill = computed<{mode: 'work' | 'new' | 'card'; kind: AiSpinKind; label: string; count: number} | null>(() => {
    if (this.atEnd()) {
      return null;
    }
    const waiting = this.waitingApproval();
    if (waiting) {
      return {mode: 'card', kind: 'think', label: aiReviewHead(this.translate, waiting.data), count: 0};
    }
    if (this.awaitingAnswer()) {
      return {mode: 'card', kind: 'think', label: this.translate.instant('ai-assistant.question.needs-answer'), count: 0};
    }
    if (this.waitingHandOver()) {
      return {mode: 'card', kind: 'think', label: this.translate.instant('ai-assistant.hand-over.needs-you'), count: 0};
    }
    if (this.loading() && !this.waitingApproval()) {
      const running = this.messages().filter((message): message is ActionChatMessage =>
        message.from === 'ACTION' && message.data.status === 'RUNNING');
      if (running.length) {
        const words = aiActionWords(running[0].data.tool, running[0].data.arguments);
        return {mode: 'work', kind: words.kind, label: aiActionText(this.translate, words, 'run'), count: 0};
      }
      const work = this.work();
      return {mode: 'work', kind: 'think', label: work ? this.translate.instant('ai-assistant.work.' + work.moment) : '', count: 0};
    }
    const count = this.newTurns();
    return count ? {mode: 'new', kind: 'think', label: this.translate.instant('ai-assistant.new-count', {count}), count} : null;
  });

  private answeredApprovals = signal<ReadonlySet<string>>(new Set());

  reopenedCards = signal<Record<string, number>>({});

  dockShown = signal(false);

  waitingApproval = computed<ApprovalChatMessage | undefined>(() => {
    if (this.autoApprove()) {
      return undefined;
    }
    const completed = this.completedExecutions();
    const answered = this.answeredApprovals();
    return this.messages()
      .filter((message): message is ApprovalChatMessage => message.from === 'APPROVAL')
      .find(message => !completed[message.data.executionId] && !answered.has(message.data.executionId) && message.data.needsApproval);
  });

  private awaitingAnswer = computed(() => this.awaitedReply() !== null);

  private awaitedReply = computed<ChatWait | null>(() => {
    if (this.loading()) {
      return null;
    }
    const messages = this.messages();
    const completed = this.completedExecutions();
    const answered = this.answeredApprovals();
    for (let i = messages.length - 1; i >= 0; i--) {
      const message = messages[i];
      if (message.from === 'USER') {
        return null;
      }
      if (message.from === 'ACTION' && message.data.tool === ASK_USER_TOOL) {
        return aiQuestionsOf(message.data.arguments).length > 0 ? 'ANSWER' : null;
      }
      if (message.from === 'APPROVAL' && completed[message.data.executionId]?.approvalStatus === ToolApprovalResult.TIMEOUT
        && !answered.has(message.data.executionId)) {
        return 'APPROVAL';
      }
    }
    return null;
  });

  private waitingHandOver = computed(() => {
    if (this.loading()) {
      return false;
    }
    const messages = this.messages();
    for (let i = messages.length - 1; i >= 0; i--) {
      const message = messages[i];
      if (message.from === 'USER') {
        return false;
      }
      if (message.from === 'ACTION' && message.data.tool === HAND_OVER_TOOL) {
        return true;
      }
    }
    return false;
  });

  suggestion = computed(() => {
    if (this.loading() || this.waitingApproval()) {
      return null;
    }
    if (!this.messages().length) {
      if (this.chatId()) {
        return null;
      }
      if (this.docked()) {
        return this.startSuggestion();
      }
      return this.showGetStarted() ? this.translate.instant('ai-assistant.get-started.suggestion') : null;
    }
    return aiTurnPrompts(this.messages())[0]?.text ?? null;
  });

  welcomePrompts = computed(() => {
    const ghost = AiChatComponent.promptKey(this.suggestion());
    return this.prompts().filter(prompt => !ghost || AiChatComponent.promptKey(prompt.message) !== ghost);
  });

  historyFailed = signal<string | null | false>(false);

  markedCopied = signal(false);

  phone = signal(AiChatComponent.matches('(max-width: 599px)'));

  creditsBlocked = signal(false);

  showHeadMark = computed(() => this.variant() === 'panel'
    && !(this.docked() && !this.chatId() && !this.messages().length && !this.loading() && !this.historyLoading()));

  private static promptKey(text: string | null | undefined): string {
    return (text ?? '').trim().toLowerCase().replace(/[\s.?!…]+$/u, '').replace(/\s+/g, ' ');
  }

  private static matches(query: string): boolean {
    return typeof matchMedia === 'function' && matchMedia(query).matches;
  }

  placeholder = computed(() => !this.waitingApproval() && !this.messages().length && this.startPlaceholder()
    ? this.startPlaceholder()
    : this.translate.instant(this.waitingApproval()
      ? 'ai-assistant.deny-placeholder'
      : this.messages().length
        ? 'ai-assistant.follow-up-prompt-placeholder'
        : 'ai-assistant.prompt-placeholder'));

  private aiChat = inject(AiChatService);
  private chats = inject(AiChatsService);
  private panelService = inject(AiAssistantPanelService);

  readonly keptEdits = this.panelService.keptEdits;

  reloadKeptEdits(): void {
    this.panelService.reloadKeptEdits();
  }

  dismissKeptEdits(): void {
    this.panelService.clearKeptEdits();
  }
  private whiteLabelingService = inject(WhiteLabelingService);
  private customMenuService = inject(CustomMenuService);
  private translate = inject(TranslateService);
  private clipboard = inject(ClipboardService);
  private store = inject(Store<AppState>);
  private userService = inject(UserService);
  private unitService = inject(UnitService);
  private authService = inject(AuthService);
  private sanitizer = inject(DomSanitizer);
  private destroyRef = inject(DestroyRef);
  private host = inject<ElementRef<HTMLElement>>(ElementRef);
  private router = inject(Router);
  private dictation = inject(AiDictationService);
  private widgetCheck = inject(AiWidgetCheckService);
  private telemetryWsService = inject(TelemetryWebsocketService);
  private zone = inject(NgZone);

  readonly hostElement = this.host.nativeElement;

  private loadChat$ = new Subject<string>();
  private cancelMessage$ = new Subject<void>();
  private messageCancelled = false;
  private shownChatId: string | undefined;
  private replyingChatId: string | undefined;
  private appliedEffects = new Set<string>();
  private logScrollBottom: number | undefined;

  private newTurnsEffect = effect(() => {
    this.messages();
    untracked(() => this.countNewTurns());
  });

  private readonly keptDrafts = new Map<string | null, string>();

  private composing = false;

  private chatIdEffect = effect(() => {
    const chatId = this.chatId() ?? null;
    untracked(() => {
      if (!(chatId === null && this.composing)) {
        this.restoreDraftOf(chatId);
      }
      if (this.fileChat !== chatId) {
        this.shownFile.set(null);
        this.fileOpen.set(false);
      }
      this.unlisting.set(null);
      if (this.arrivedPending() !== chatId) {
        this.arrivedPending.set(null);
      }
      this.newChatAutoApprove.set(false);
      this.unlisted.set(new Set(AiChatComponent.storedList(chatId ? AiChatComponent.UNLISTED_KEY + chatId : null)));
      this.show(chatId);
    });
  });

  level = computed(() => {
    const chat = this.chat();
    return chat ? this.chats.levelOf(chat) : null;
  });

  statusTip = computed(() => {
    const chat = this.chat();
    return chat ? this.chats.tipOf(chat) : '';
  });

  private openChatEffect = effect(onCleanup => {
    const chatId = this.chatId();
    untracked(() => this.chats.setOpen(chatId, true));
    onCleanup(() => untracked(() => this.chats.setOpen(chatId, false)));
  });

  private waitingEffect = effect(onCleanup => {
    const chatId = this.chatId();
    const wait: ChatWait | null = this.waitingApproval() ? 'APPROVAL' : this.awaitedReply();
    untracked(() => this.chats.setWaiting(chatId, wait));
    onCleanup(() => untracked(() => this.chats.setWaiting(chatId, null)));
  });

  private deletedChatEffect = effect(() => {
    const chatId = this.chatId();
    if (chatId && this.chats.loaded() && !this.chats.listFailed() && !this.chats.find(chatId)) {
      untracked(() => this.chatId.set(undefined));
    }
  });

  private deletedDraftsEffect = effect(() => {
    if (!this.chats.loaded() || this.chats.listFailed()) {
      return;
    }
    const ids = new Set(this.chats.chats().map(chat => chat.id));
    untracked(() => {
      for (const chatId of [...this.keptDrafts.keys()]) {
        if (chatId !== null && !ids.has(chatId)) {
          this.keptDrafts.delete(chatId);
        }
      }
    });
  });

  ngOnInit(): void {
    if (typeof ResizeObserver !== 'undefined') {
      const head = new ResizeObserver(() => {
        const width = this.hostElement.querySelector('.ai-chat-head')?.clientWidth ?? 0;
        this.headNarrow.set(width > 0 && width < AI_NARROW_HEAD_WIDTH);
      });
      head.observe(this.hostElement);
      this.destroyRef.onDestroy(() => head.disconnect());
    }
    this.loadChat$.pipe(
      switchMap(id => this.aiChat.getChatMessages(id, {ignoreLoading: true, ignoreErrors: true}).pipe(
        catchError(err => {
          this.historyLoading.set(false);
          this.historyFailed.set(this.serviceStatus.report(err) ? null : this.serverReason(err));
          return EMPTY;
        })
      )),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(messages => {
      this.historyLoading.set(false);
      this.historyFailed.set(false);
      this.showHistory(messages);
      this.resumeTurn(this.chatId());
    });
    if (typeof matchMedia === 'function') {
      const phone = matchMedia('(max-width: 599px)');
      const onPhone = () => this.phone.set(phone.matches);
      phone.addEventListener('change', onPhone);
      this.destroyRef.onDestroy(() => phone.removeEventListener('change', onPhone));
    }
    const credits = watchAiCredits(this.telemetryWsService, this.zone, update => {
      if (update.count !== undefined) {
        this.creditsCount = update.count;
      }
      if (update.limit !== undefined) {
        this.creditsLimit = update.limit;
      }
      if (update.state) {
        this.creditsState = update.state;
      }
      this.creditsBlocked.set(this.creditsState === ApiUsageStateValue.DISABLED
        || (this.creditsLimit > 0 && this.creditsCount >= this.creditsLimit));
    });
    this.destroyRef.onDestroy(() => credits.unsubscribe());
  }

  private creditsCount = 0;

  private creditsLimit = 0;

  private creditsState: string | null = null;

  private creditsNotice: AiNotice | null = null;

  private creditsEffect = effect(() => {
    const blocked = this.creditsBlocked();
    untracked(() => {
      if (blocked && this.notice()?.kind !== 'block') {
        this.setNotice('block', 'block', 'credits-used-up');
        this.creditsNotice = this.notice();
      } else if (!blocked && this.creditsNotice) {
        if (this.notice() === this.creditsNotice) {
          this.notice.set(null);
        }
        this.creditsNotice = null;
      }
    });
  });

  retryHistory(): void {
    const chatId = this.chatId();
    if (!chatId) {
      return;
    }
    this.historyFailed.set(false);
    this.historyLoading.set(true);
    this.loadChat$.next(chatId);
  }

  ngOnDestroy(): void {
    this.cancelActiveMessage();
    clearTimeout(this.markedCopiedTimer);
  }

  toggleFullscreen(): void {
    const log = this.host.nativeElement.querySelector('.ai-chat-body');
    this.logScrollBottom = log ? log.scrollHeight - log.clientHeight - log.scrollTop : undefined;
    this.fullscreen.set(!this.fullscreen());
  }

  onFullscreenChanged(fullscreen: boolean): void {
    this.fullscreen.set(fullscreen);
    const scrollBottom = this.logScrollBottom;
    if (scrollBottom !== undefined) {
      setTimeout(() => {
        const log = this.host.nativeElement.querySelector('.ai-chat-body');
        if (log) {
          log.scrollTop = log.scrollHeight - log.clientHeight - scrollBottom;
        }
      });
    }
  }

  focus(): void {
    if (!this.messages().length && !this.chatId() && AiChatComponent.matches('(hover: none) and (pointer: coarse)')) {
      return;
    }
    const field = this.hostElement.querySelector<HTMLTextAreaElement>('.ai-chat-composer textarea');
    if (field) {
      field.focus({preventScroll: true});
    } else {
      this.promptInput?.focus();
    }
  }

  levelOf(chat: ChatInfo): ChatLevel | null {
    return this.chats.levelOf(chat);
  }

  newChat(): void {
    this.chatId.set(undefined);
    setTimeout(() => this.focus());
  }

  keepDraftForCompose(): void {
    this.promptInput?.dictation.abort();
    this.keepDraftOf(this.chatId() ?? null);
    this.composing = true;
  }

  private restoreDraftOf(chatId: string | null): void {
    const draft = this.keptDrafts.get(chatId);
    if (draft !== undefined) {
      this.keptDrafts.delete(chatId);
      setTimeout(() => {
        if (!this.promptInput) {
          return;
        }
        if ((this.promptInput.message.value ?? '').trim()) {
          if (!this.keptDrafts.has(chatId)) {
            this.keptDrafts.set(chatId, draft);
          }
        } else {
          this.promptInput.setValue(draft);
        }
      });
    }
  }

  private keepDraftOf(chatId: string | null): void {
    if (!this.promptInput) {
      return;
    }
    const draft = this.promptInput.message.value ?? '';
    if (draft.trim()) {
      this.keptDrafts.set(chatId, draft);
    } else {
      this.keptDrafts.delete(chatId);
    }
  }

  composeText(text: string): void {
    this.composing = false;
    this.promptInput?.setValue(text);
    setTimeout(() => this.focus());
  }

  sendComposed(text: string): void {
    this.composing = false;
    this.sendMsgFromUser({message: text, resources: []});
  }

  ask(message: string, secrets?: Record<string, string>, skippedQuestions = false): void {
    const prompt: AiPromptMessage = secrets ? {message, resources: [], secrets} : {message, resources: []};
    if (skippedQuestions) {
      prompt.skippedQuestions = true;
    }
    this.sendMsgFromUser(prompt);
  }

  showFile(file: AiFile): void {
    this.shownFile.set(file);
    this.fileChat = this.chatId();
    this.fileMarks.set(null);
    this.fileOpen.set(true);
  }

  isShownFile(file: AiFile): boolean {
    return this.fileOpen() && this.shownFile()?.name === file.name;
  }

  askUnlist(file: AiFile, event: Event): void {
    event.preventDefault();
    event.stopPropagation();
    this.unlisting.set(file.name);
    setTimeout(() => document.querySelector<HTMLElement>('.art-list-confirm .art-list-no')?.focus());
  }

  keepListed(event: Event): void {
    event.stopPropagation();
    this.unlisting.set(null);
  }

  unlist(file: AiFile, event: Event): void {
    event.stopPropagation();
    const chatId = this.chatId();
    const next = new Set(this.unlisted()).add(file.name);
    this.unlisted.set(next);
    this.unlisting.set(null);
    if (chatId) {
      AiChatComponent.store(AiChatComponent.UNLISTED_KEY + chatId, JSON.stringify([...next]));
    }
    this.showToast(this.translate.instant('ai-assistant.file.unlisted', {name: escapeHtml(file.name)}), 'success');
  }

  onFileDiscarded(file: AiFile): void {
    this.showToast(this.translate.instant('ai-assistant.file.discarded', {name: escapeHtml(file.name)}), 'success');
  }

  private saveFile(content: string): Promise<boolean> {
    const chatId = this.chatId();
    const file = this.shownFile();
    if (!chatId || !file) {
      return Promise.resolve(false);
    }
    return new Promise(resolve => this.aiChat.updatedChat(chatId, {fileEdit: {executionId: file.executionId, content}}, {ignoreLoading: true, ignoreErrors: true})
      .subscribe({
        next: () => {
          this.messages.update(messages => messages.map(message => message.from === 'ACTION' && message.data.executionId === file.executionId
            ? {...message, data: {...message.data, arguments: {...(message.data.arguments as object), content}, edited: true}} : message));
          const saved = aiFileOf(file.executionId, {name: file.name, content, summary: file.summary}, true);
          if (saved) {
            this.shownFile.set(saved);
          }
          resolve(true);
        },
        error: err => {
          this.showErrorMessage(err);
          resolve(false);
        }
      }));
  }

  private static storedList(key: string | null): string[] {
    if (!key) {
      return [];
    }
    try {
      const value = JSON.parse(localStorage.getItem(key) ?? '[]');
      return Array.isArray(value) ? value.filter(item => typeof item === 'string') : [];
    } catch {
      return [];
    }
  }

  toggleFileWrap(): void {
    this.fileWrap.update(wrap => !wrap);
    writeStored(AiChatComponent.FILE_WRAP_KEY, String(this.fileWrap()));
  }

  copyFile(file: AiFile): void {
    if (this.clipboard.copyFromContent(file.content)) {
      this.fileCopied.set(true);
      clearTimeout(this.fileCopiedTimer);
      this.fileCopiedTimer = setTimeout(() => this.fileCopied.set(false), 1500);
    }
  }

  downloadFile(file: AiFile): void {
    downloadAiFile(file);
  }

  downloadFileAsPng(file: AiFile): void {
    downloadAiFileAsPng(file).catch(() => this.store.dispatch(new ActionNotificationShow(
      aiToast(this.translate.instant('ai-assistant.file.png-failed'), 'error', this.toastTarget()))));
  }

  runPlan(event: {run: AiPlanRun; steps: AiPlanStep[]}): void {
    if (this.planStarting()) {
      return;
    }
    const left = event.run.skipped.map(number => this.translate.instant('ai-assistant.plan.leave-out',
      {number, text: event.steps[number - 1]?.text ?? ''}));
    const message = [this.translate.instant('ai-assistant.plan.run-prompt'), ...left].join('\n');
    const send = () => this.sendMsgFromUser({message, resources: [], planRun: event.run.mode === 'plan'});
    const autoApprove = event.run.mode === 'plan' ? this.autoApprove() : event.run.mode === 'auto';
    const chatId = this.chatId();
    if (autoApprove === this.autoApprove() || !chatId) {
      send();
      return;
    }
    this.planStarting.set(true);
    this.chats.setAutoApprove(chatId, autoApprove).pipe(
      finalize(() => this.planStarting.set(false))
    ).subscribe({
      complete: send,
      error: err => this.showErrorMessage(err)
    });
  }

  changePlan(): void {
    this.ask(this.translate.instant('ai-assistant.plan.change-ask'));
  }

  openAllChats(): void {
    this.router.navigate(['/ai-assistant']);
    this.closed.emit();
  }

  startRename(): void {
    this.titleRef?.startRename();
  }

  rename(title: string): void {
    const chat = this.chat();
    if (chat) {
      this.chats.rename(chat.id, title).subscribe({error: err => this.showErrorMessage(err)});
    }
  }

  togglePinned(): void {
    const chat = this.chat();
    if (chat) {
      this.chats.setPinned(chat.id, !chat.pinned).subscribe({error: err => this.showErrorMessage(err)});
    }
  }

  deleteChat(): void {
    const chat = this.chat();
    if (chat) {
      this.chats.confirmAndDelete(chat).subscribe({error: err => this.showErrorMessage(err)});
    }
  }

  setAutoApprove(enabled: boolean): void {
    const chatId = this.chatId();
    if (chatId) {
      this.chats.setAutoApprove(chatId, enabled).subscribe({error: err => this.showErrorMessage(err)});
    } else {
      this.newChatAutoApprove.set(enabled);
    }
  }

  stopWait(): void {
    const chatId = this.chatId();
    if (!chatId || !this.loading() || this.stoppingWait) {
      return;
    }
    this.stoppingWait = true;
    this.aiChat.stopWait(chatId, {ignoreLoading: true, ignoreErrors: true}).pipe(
      finalize(() => this.stoppingWait = false)
    ).subscribe({
      error: () => this.stop()
    });
  }

  stop(): void {
    const chatId = this.chatId();
    if (!chatId || !this.loading() || this.stopping()) {
      return;
    }
    this.stopping.set(true);
    const reconnecting = this.reconnectPending;
    if (reconnecting) {
      this.stopReconnecting();
    }
    const again = this.notice()?.key?.startsWith('stop-failed');
    if (again) {
      this.setNotice('info', 'sync', 'stopping-again', undefined, true);
    }
    this.aiChat.stopChat(chatId, {ignoreLoading: true, ignoreErrors: true}).subscribe({
      complete: () => {
        if (this.notice()?.key === 'stopping-again' || this.notice()?.key?.startsWith('stop-failed')) {
          this.notice.set(null);
        }
      },
      error: err => {
        this.stopping.set(false);
        if (reconnecting) {
          return;
        }
        if (aiServiceUnreachable(err)) {
          this.setNotice('warn', 'stop_circle', again ? 'stop-failed-still' : 'stop-failed', undefined, again);
        } else {
          if (again) {
            this.notice.set(null);
          }
          this.showErrorMessage(err, 'ai-assistant.not-sent.stop');
        }
      }
    });
  }

  onApprovalAction(event: ApprovalResult, typed = false): void {
    const chatId = this.chatId();
    if (event.autoApprove && chatId) {
      this.chats.setAutoApprove(chatId, true).subscribe({error: err => this.showErrorMessage(err)});
    }
    this.answeredApprovals.update(set => new Set(set).add(event.executionId));
    const workBefore = this.work();
    this.setWork(event.approved ? 'applying-change' : event.reason ? 'reading-what-to-change' : 'going-through-results');
    if (event.reason) {
      this.denyReasons.update(reasons => ({...reasons, [event.executionId]: event.reason}));
    }
    const result: ApprovalResult = {executionId: event.executionId, approved: event.approved};
    if (event.reason) {
      result.reason = event.reason;
    }
    if (event.reply) {
      result.reply = true;
    }
    this.aiChat.resolveToolApproval(result, {ignoreLoading: true, ignoreErrors: true}).subscribe({
      next: status => {
        if (this.chatId() !== chatId) {
          return;
        }
        if (typed && event.reply && !event.approved && status === ToolApprovalResult.APPROVED) {
          this.denyReasons.update(({[event.executionId]: _, ...rest}) => rest);
          this.approvedByReply.update(set => new Set(set).add(event.executionId));
          this.setWork('applying-change');
        }
      },
      error: err => {
        if (this.chatId() !== chatId) {
          return;
        }
        if (this.isCardGone(err)) {
          this.reloadCardAnswered(chatId);
          return;
        }
        this.reopenCard(event.executionId);
        this.work.set(workBefore);
        if (typed && event.reason) {
          this.promptInput?.setValue(event.reason);
        }
        this.showFailure(err, 'answer');
      }
    });
  }

  startExample(example: AiGetStartedExample): void {
    this.promptInput?.setValue(this.translate.instant('ai-assistant.get-started.example.' + example.key + '.prompt'));
    if (example.file) {
      this.promptInput?.openFilePicker();
    }
  }

  startTask(task: string): void {
    this.promptInput?.setValue(this.translate.instant('ai-assistant.task.' + task + '.prompt'));
  }

  onRate(event: AnswerRatingEvent): void {
    const answer = this.answerAt(event.index);
    if (answer) {
      aiRateAnswer(event, answer.rating, this.answerFeedback(answer));
    }
  }

  onReport(event: AnswerReportEvent): void {
    const answer = this.answerAt(event.index);
    if (answer) {
      aiReportAnswer(event, this.answerFeedback(answer), () => this.showToast(this.translate.instant('ai-assistant.feedback.thanks'), 'success'));
    }
  }

  private answerFeedback(answer: GeneralChatMessage): AiAnswerFeedback {
    return {
      patch: patch => this.patchAnswer(answer, patch),
      send: feedback => this.chats.sendFeedback(this.chatId(), {answer: answer.content, ...feedback}),
      failed: () => this.showErrorToast(this.translate.instant('ai-assistant.feedback.failed'))
    };
  }

  private answerAt(index: number): GeneralChatMessage | null {
    const message = this.messages()[index];
    return this.chatId() && message?.from === 'AI' && message.content ? message : null;
  }

  private patchAnswer(answer: GeneralChatMessage, patch: Partial<GeneralChatMessage>): void {
    this.messages.update(list => list.map(message => message === answer || (message.from === 'AI' && message.content === answer.content
      && message.time === answer.time) ? {...message, ...patch} as GeneralChatMessage : message));
  }

  answerLater(event: ApprovalResult): void {
    if (event.reason) {
      this.denyReasons.update(reasons => ({...reasons, [event.executionId]: event.reason}));
    }
    this.answeredApprovals.update(set => new Set(set).add(event.executionId));
    if (!this.runAgain(event.approved ? 'approve' : 'deny', event.executionId, event.reason)) {
      this.reopenCard(event.executionId);
    }
  }

  private reopenCard(executionId: string): void {
    this.answeredApprovals.update(set => {
      const next = new Set(set);
      next.delete(executionId);
      return next;
    });
    this.denyReasons.update(({[executionId]: _, ...rest}) => rest);
    this.reopenedCards.update(map => ({...map, [executionId]: (map[executionId] ?? 0) + 1}));
    this.completedExecutions.update(map => map[executionId] ? {...map, [executionId]: {...map[executionId]}} : map);
  }

  sendMsgFromUser(prompt: AiPromptMessage): void {
    if (prompt.quote) {
      prompt = {message: aiQuoteText(prompt.quote, prompt.message), resources: prompt.resources};
      this.composerQuote.set(null);
    }
    const waiting = this.waitingApproval();
    if (waiting) {
      if (prompt.message.trim()) {
        this.onApprovalAction({executionId: waiting.data.executionId, approved: false, reason: prompt.message.trim(),
          reply: !waiting.data.destructive}, true);
      }
      return;
    }
    const userMessage: GeneralChatMessage = prompt.resources.length
      ? {from: 'USER', content: prompt.message, resources: prompt.resources, time: Date.now()}
      : {from: 'USER', content: prompt.message, time: Date.now()};
    const startedFrom = this.messages().length ? undefined : this.startingPage();
    if (startedFrom) {
      userMessage.startedFrom = startedFrom;
    }
    if (prompt.planRun) {
      this.planRunMessages.add(userMessage);
    }
    this.sendTry = AiChatComponent.SEND_RETRY_NOTICES.has(this.notice()?.key ?? '');
    if (this.sendTry) {
      this.setNotice('info', 'sync', 'sending-again', undefined, true);
    } else {
      this.clearPassingNotice();
    }
    this.messages.update(list => [...list, userMessage]);
    if (this.loading() && this.chatId()) {
      this.sendWhileWorking(prompt, userMessage);
      return;
    }
    const closed = this.closeWaitingCards();
    this.sendMessage(prompt, undefined, {undo: () => {
      this.reopenWaitingCards(closed);
      this.restoreLastPrompt();
    }}).subscribe({
      error: err => {
        if (this.isConnectionLost(err) && this.chatId()) {
          this.setNotice('warn', 'wifi_off', 'connection-lost');
          this.resumeTurn(this.chatId(), true);
          return;
        }
        this.reopenWaitingCards(closed);
        this.onSendFailed(err, userMessage);
      }
    });
  }

  private startingPage(): AiStartedFrom | undefined {
    const view = this.clientContext()?.view;
    if (!view?.type || this.variant() !== 'panel') {
      return undefined;
    }
    if (view.entityId) {
      return {type: view.type, entityId: view.entityId};
    }
    if (isAiTitledView(view.type)) {
      return view.title || view.path ? {type: view.type, title: view.title, path: view.path} : undefined;
    }
    return view.type.endsWith('_LIST') || view.type === 'NOTIFICATION_INBOX' ? {type: view.type} : undefined;
  }

  reload(): void {
    const chatId = this.shownChatId;
    if (!chatId || this.loading()) {
      return;
    }
    this.keepDraftOf(chatId);
    this.open(chatId);
    this.restoreDraftOf(chatId);
  }

  private show(chatId: string | undefined): void {
    if (chatId === this.shownChatId) {
      return;
    }
    this.keepDraftOf(this.shownChatId ?? null);
    this.open(chatId);
  }

  private open(chatId: string | undefined): void {
    this.reloadAfterTurn = null;
    this.cancelActiveMessage();
    this.titleRef?.cancelRename();
    this.shownChatId = chatId;
    this.resetLogPosition(0);
    this.messages.set([]);
    this.limitOut.set(null);
    if (!this.wasServiceDown) {
      this.clearPassingNotice();
    }
    this.completedExecutions.set({});
    this.toolDurations.set({});
    this.denyReasons.set({});
    this.approvedByReply.set(new Set());
    this.answeredApprovals.set(new Set());
    this.reopenedCards.set({});
    this.historyLoading.set(!!chatId);
    this.historyFailed.set(false);
    if (this.notice()?.kind === 'block' && this.notice() !== this.creditsNotice) {
      this.notice.set(null);
    }
    if (chatId) {
      this.loadChat$.next(chatId);
    } else {
      setTimeout(() => this.focus());
    }
  }

  resume(): void {
    this.runAgain('resume');
  }

  deviceArrived(): void {
    this.arrivedPending.set(this.chatId() ?? null);
  }

  runAgain(again: AiRunAgain, executionId?: string, reason?: string): boolean {
    if (this.loading() || !this.chatId() || this.waitingApproval()) {
      return false;
    }
    const failed = again === 'retry' ? this.messages().filter(message => (message as GeneralChatMessage).status === 'INCOMPLETE') : [];
    const marker: GeneralChatMessage | null = again === 'retry' || again === 'resume'
      ? {from: 'AI', content: '', status: again === 'retry' ? 'RETRIED' : 'RESUMED', time: Date.now()} : null;
    const closed = again === 'retry' || again === 'resume' ? this.closeWaitingCards() : [];
    const undo = () => {
      this.messages.update(list => [...list.filter(message => message !== marker), ...failed]);
      this.reopenWaitingCards(closed);
      if (executionId) {
        this.reopenCard(executionId);
      }
    };
    this.clearPassingNotice();
    this.messages.update(list => [...list.filter(message => !failed.includes(message)), ...(marker ? [marker] : [])]);
    this.sendMessage({message: '', resources: []}, {again, executionId, reason}, {undo, rerun: true}).subscribe({
      error: err => {
        if (this.isConnectionLost(err) && this.chatId()) {
          this.setNotice('warn', 'wifi_off', 'connection-lost');
          this.resumeTurn(this.chatId(), true);
          return;
        }
        const answering = again === 'approve' || again === 'deny';
        if (answering && this.isCardGone(err)) {
          this.messages.update(list => list.filter(message => message !== marker));
          this.reloadCardAnswered(this.chatId());
          return;
        }
        undo();
        const limitType = aiCreditsLimitOf(err);
        if (limitType) {
          this.creditsOut.set(limitType);
        } else {
          setTimeout(() => this.showFailure(err, answering ? 'answer' : 'again'), 0);
        }
      }
    });
    return true;
  }

  private sendWhileWorking(prompt: AiPromptMessage, userMessage: ChatMessage): void {
    const chatId = this.chatId();
    let ownTurn = false;
    this.chats.addPrompt(chatId, prompt.message);
    this.aiChat.sendChatMessage(chatId, this.chatRequest(prompt), {ignoreLoading: true, ignoreErrors: true}).pipe(
      takeUntil(this.cancelMessage$),
      concatMap(event => {
        if (event.event === 'messageQueued') {
          return of(event);
        }
        if (!ownTurn && !this.loading()) {
          ownTurn = true;
          this.chats.clearFailure(chatId);
          this.startLoading();
        }
        return this.handleChatEvent(event, {undo: () => this.restoreMessage(userMessage)});
      }),
      finalize(() => {
        if (ownTurn) {
          this.endTurnStream();
        }
      })
    ).subscribe({
      error: err => this.onSendFailed(err, userMessage, true)
    });
  }

  private discardFreshChat(): void {
    const chatId = this.freshChatId;
    this.freshChatId = null;
    if (!chatId || chatId !== this.chatId()) {
      return;
    }
    this.chats.discard(chatId).subscribe();
    this.shownChatId = undefined;
    this.chatId.set(undefined);
  }

  private onSendFailed(err: any, userMessage: ChatMessage, midRun = false): void {
    const limitType = aiCreditsLimitOf(err);
    if (limitType) {
      this.endSendTry();
      this.restoreLastPrompt();
      if (!midRun) {
        this.discardFreshChat();
      }
      this.creditsOut.set(limitType);
      return;
    }
    this.restoreMessage(userMessage);
    if (!midRun) {
      this.discardFreshChat();
    }
    setTimeout(() => this.showFailure(err, 'send'), 0);
  }

  private showFailure(err: any, action: 'send' | 'answer' | 'again'): void {
    const status = err instanceof HttpErrorResponse ? err.status : undefined;
    if (action === 'send' && (status === 401 || status === 403)) {
      const reason = this.serverReason(err);
      if (reason) {
        this.sendTry = false;
        this.setNoticeText('block', 'block', reason);
        return;
      }
    }
    const failure = aiServiceFailureOf(err);
    if (failure) {
      const {icon, key} = aiServiceFailureNotice(failure, action);
      const again = action === 'send' && this.sendTry;
      this.sendTry = false;
      this.setNotice('warn', icon, again ? aiServiceSendStillKey(key) : key, undefined, again);
      return;
    }
    this.endSendTry();
    this.showErrorMessage(err, 'ai-assistant.not-sent.' + (action === 'send' ? 'message' : action));
  }

  private isCardGone(err: any): boolean {
    if (!(err instanceof HttpErrorResponse)) {
      return false;
    }
    return err.status === 404 || err.status === 410;
  }

  private serverReason(err: any): string | null {
    let body = err?.error;
    if (typeof body === 'string') {
      const text = body.trim();
      if (!text || /^<(!doctype|html)/i.test(text)) {
        return null;
      }
      try {
        body = JSON.parse(text);
      } catch {
        return text;
      }
    }
    const message = body && typeof body === 'object' ? body.message : null;
    return typeof message === 'string' && message.trim() ? message.trim() : null;
  }

  private chatRequest(prompt: AiPromptMessage): SendChatMessageRequest {
    const request: SendChatMessageRequest = {message: prompt.message};
    if (prompt.resources.length) {
      request.resources = prompt.resources.map(resource => resource.id);
    }
    const context = this.clientContext();
    request.clientContext = context ? {...context, os: context.os ?? aiClientOs()}
      : {timeZone: getDefaultTimezone(), os: aiClientOs()} as AiChatClientContext;
    const card = [...this.messages()].reverse().find((message): message is ActionChatMessage =>
      message.from === 'ACTION' && message.data.tool === HAND_OVER_TOOL);
    const progress = card ? aiHandOverProgress(card.data.executionId) : null;
    if (progress?.ticks.length) {
      request.clientContext.handOver = {title: progress.title, ticked: progress.ticked, steps: progress.steps};
    }
    if (prompt.skippedQuestions) {
      request.clientContext.skippedQuestions = true;
    }
    if (prompt.planRun) {
      request.clientContext.planRun = true;
    }
    if (prompt.secrets) {
      request.secrets = prompt.secrets;
    }
    const editorDraft = this.panelService.editorDraft();
    if (editorDraft) {
      request.editorDraft = editorDraft;
    }
    return request;
  }

  private sendMessage(prompt: AiPromptMessage, again?: {again: AiRunAgain; executionId?: string; reason?: string},
                      refused?: AiRefusal): Observable<ChatEvent> {
    this.messageCancelled = false;
    const startOrContinue$ = this.chatId()
      ? of(null)
      : this.chats.create(AiChatComponent.NEW_CHAT_TITLE, this.newChatAutoApprove()).pipe(
        tap(chat => {
          if (this.variant() === 'panel') {
            this.panelService.noteStartedHere(chat.id);
          }
          this.freshChatId = chat.id;
          this.shownChatId = chat.id;
          this.chatId.set(chat.id);
        })
      );
    const request = this.chatRequest(prompt);
    this.limitOut.set(null);
    if (again) {
      request.again = again.again;
      if (again.executionId) {
        request.executionId = again.executionId;
      }
      if (again.reason) {
        request.reason = again.reason;
      }
    }
    this.setWork('reading-request', true);
    this.loading.set(true);
    return startOrContinue$.pipe(
      tap(() => {
        this.chats.clearFailure(this.chatId());
        if (!again) {
          this.chats.addPrompt(this.chatId(), prompt.message);
        }
        this.startLoading();
      }),
      switchMap(() => this.aiChat.sendChatMessage(this.chatId(), request, {ignoreLoading: true, ignoreErrors: true})),
      takeUntil(this.cancelMessage$),
      concatMap(event => this.handleChatEvent(event, refused)),
      finalize(() => this.endTurnStream())
    );
  }

  private resumeTurn(chatId: string, afterConnectionLoss = false): void {
    if (!chatId) {
      return;
    }
    let resumed = false;
    this.messageCancelled = false;
    if (afterConnectionLoss) {
      this.reconnectPending = true;
      this.startReconnecting();
    }
    const attempt$ = timer(afterConnectionLoss ? AiChatComponent.RESUME_DELAY_MS : 0).pipe(
      tap(() => {
        if (afterConnectionLoss) {
          this.startReconnecting();
        }
      }),
      switchMap(() => this.aiChat.resumeChat(chatId, {ignoreLoading: true, ignoreErrors: true})),
      concatMap(event => this.isServiceUnavailable(event) && (afterConnectionLoss || !resumed) ? throwError(() => event) : of(event))
    );
    attempt$.pipe(
      retry({
        count: afterConnectionLoss ? AiChatComponent.RESUME_ATTEMPTS : 0,
        delay: (error, attempt) => this.isConnectionLost(error) || this.isServiceUnavailable(error)
          ? timer(Math.min(attempt * AiChatComponent.RESUME_DELAY_MS, AiChatComponent.RESUME_MAX_DELAY_MS))
          : throwError(() => error)
      }),
      takeUntil(this.cancelMessage$),
      concatMap(event => {
        if (event.event === 'turnResumed') {
          resumed = true;
          this.chats.clearFailure(chatId);
          if (afterConnectionLoss) {
            this.setNotice('info', 'wifi', 'connected-again', AiChatComponent.NOTICE_MS);
          }
          this.startLoading();
          this.dropRunningReply();
          return of(event);
        }
        return this.handleChatEvent(event);
      }),
      finalize(() => {
        if (afterConnectionLoss) {
          this.reconnectPending = false;
          this.stopLoading();
          this.reloadIfCardAnswered();
        } else if (resumed) {
          this.endTurnStream();
        }
      })
    ).subscribe({
      error: () => {
        if (afterConnectionLoss) {
          this.setNotice('warn', 'wifi_off', 'reconnect-failed');
        }
      },
      complete: () => {
        if (this.messageCancelled || this.chatId() !== chatId || !afterConnectionLoss && this.reconnectPending) {
          return;
        }
        if (afterConnectionLoss && !resumed) {
          this.setNotice('info', 'wifi', 'connected-again', AiChatComponent.NOTICE_MS);
        }
        if (resumed || afterConnectionLoss) {
          this.chats.clearFailure(chatId);
          this.aiChat.getChatMessages(chatId, {ignoreLoading: true, ignoreErrors: true})
            .pipe(takeUntil(this.cancelMessage$))
            .subscribe(messages => this.showHistory(messages));
        }
      }
    });
  }

  private handleChatEvent(event: ChatEvent, refused?: AiRefusal): Observable<ChatEvent> {
    if (event.event) {
      this.endSendTry();
    }
    if (event.event && event.event !== 'error' && event.event !== 'chatTitleGenerated') {
      this.freshChatId = null;
    }
    switch (event.event) {
      case 'assistantDelta':
        this.appendDelta(event.data.text);
        break;
      case 'thinking': {
        if (event.data?.headline && !event.data.tool && this.showProgress(event.data.headline)) {
          break;
        }
        const headline = this.thinkingHeadline(event.data);
        if (headline) {
          this.work.update(work => ({...(work ?? {moment: 'going-through-results' as AiWorkMoment, since: Date.now()}), headline}));
        }
        break;
      }
      case 'assistantMessage':
        this.messages.update(list => [...this.withoutStreaming(list), {
          from: 'AI', content: event.data.message, time: Date.now(),
          ...(event.data.references?.length ? {references: event.data.references} : {}),
          ...(event.data.severities?.length ? {severities: event.data.severities} : {}),
          ...(event.data.readings?.length ? {readings: event.data.readings} : {})
        }]);
        break;
      case 'toolExecutionRequested':
        this.handleToolApproval(event);
        break;
      case 'toolExecutionResult': {
        const replayed = this.completedExecutions()[event.data.executionId]?.approvalStatus === event.data.approvalStatus;
        this.completedExecutions.update(map => ({...map, [event.data.executionId]: event.data}));
        if (event.data.executionStatus === 'SUCCESS' && !replayed) {
          const call = this.messages().find(message => (message.from === 'APPROVAL' || message.from === 'ACTION')
            && message.data.executionId === event.data.executionId);
          if (call?.from === 'APPROVAL' || call?.from === 'ACTION') {
            this.applySideEffects(event.data.executionId, call.data.tool, call.data.arguments);
            this.openCreatedReportTemplate(call.data.tool, event.data.affectedEntities);
            this.openCreatedDashboard(call.data.tool, event.data.affectedEntities);
            this.openCreatedWidget(call.data.tool, event.data.affectedEntities);
            this.openCreatedScadaSymbol(call.data.tool, call.data.arguments, event.data.result);
            this.leaveDeletedScadaSymbol(call.data.tool, call.data.arguments);
          }
        }
        if (event.data.affectedEntities?.length && !replayed) {
          this.emitUpdated(event.data.affectedEntities);
        }
        break;
      }
      case 'toolStarted':
        this.work.update(work => work?.headline ? {moment: work.moment, since: work.since} : work);
        this.startAction(event.data);
        this.runClientTool(event.data);
        break;
      case 'toolFinished':
        this.finishAction(event.data);
        break;
      case 'limitReached':
        this.limitOut.set(event.data);
        break;
      case 'turnStopped':
        this.messages.update(list => [...this.endStreaming(list), {from: 'AI', content: this.translate.instant('ai-assistant.stopped'), status: 'STOPPED', time: Date.now()}]);
        break;
      case 'chatTitleGenerated':
        if (this.chatId() && event.data.title) {
          this.chats.setTitle(this.chatId(), event.data.title);
        }
        break;
      default:
        if (event.event === 'error' && event.data?.reason === 'CARD_ANSWERED') {
          this.messages.update(list => this.endStreaming(list));
          this.reloadAfterTurn = this.chatId();
        } else if (event.event === 'error' && event.data?.code === 'CREDITS_USED_UP' && this.ranSteps()) {
          this.creditsOut.set('POOL');
          this.messages.update(list => [...this.endStreaming(list), {from: 'AI', content: '', status: 'INCOMPLETE',
            failure: {reason: 'CREDITS_USED_UP'}, time: Date.now()}]);
        } else if (event.event === 'error' && event.data?.code) {
          if (refused) {
            refused.undo();
          } else {
            this.restoreLastPrompt();
          }
          if (event.data.code === 'CREDITS_USED_UP') {
            if (!refused?.rerun) {
              this.discardFreshChat();
            }
            this.creditsOut.set('POOL');
          } else {
            this.setNotice('warn', 'hourglass_top', 'rate-limited');
          }
        } else if (this.isServiceUnavailable(event) && this.chatId()) {
          const chatId = this.chatId();
          this.messages.update(list => this.endStreaming(list));
          this.setNotice('warn', 'wifi_off', 'service-unavailable');
          this.reconnectPending = true;
          this.startReconnecting();
          setTimeout(() => {
            if (!this.messageCancelled && this.chatId() === chatId) {
              this.resumeTurn(chatId, true);
            }
          });
        } else if (event.event === 'error') {
          const message = event.data?.message || this.translate.instant('ai-assistant.run-failed');
          this.chats.setFailed(this.chatId(), message);
          const failure = {reason: event.data?.reason};
          this.messages.update(list => [...this.endStreaming(list), {from: 'AI', content: message, status: 'INCOMPLETE', failure, time: Date.now()}]);
        }
    }
    return of(event);
  }

  onLogScroll(area: HTMLElement): void {
    aiTrackLogScroll(area, {scrolled: this.scrolled, atEnd: this.atEnd, newTurns: this.newTurns}, () => this.seenMessages = this.messages().length);
  }

  goToEnd(area: HTMLElement): void {
    const behavior: ScrollBehavior = matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth';
    const card = this.pill()?.mode === 'card' ? this.waitingCard(area) : null;
    if (!card) {
      area.scrollTo({top: area.scrollHeight, behavior});
      return;
    }
    const top = area.getBoundingClientRect().top;
    const composerTop = this.composer()?.nativeElement.getBoundingClientRect().top;
    const bottom = composerTop ?? area.getBoundingClientRect().bottom;
    const box = card.getBoundingClientRect();
    const delta = box.top < top || box.height + 16 > bottom - top ? box.top - top - 8 : box.bottom - bottom + 8;
    area.scrollTo({top: area.scrollTop + delta, behavior});
  }

  private waitingCard(area: HTMLElement): HTMLElement | null {
    const selector = this.waitingApproval() ? 'tb-ai-approval-card'
      : this.awaitingAnswer() ? 'tb-ai-question, tb-ai-approval-card'
        : this.waitingHandOver() ? 'tb-ai-hand-over' : null;
    if (!selector) {
      return null;
    }
    const cards = area.querySelectorAll<HTMLElement>(selector);
    return cards.length ? cards[cards.length - 1] : null;
  }

  private countNewTurns(): void {
    const total = this.messages().length;
    if (this.atEnd() || total <= this.seenMessages) {
      this.seenMessages = total;
      return;
    }
    const added = total - this.seenMessages;
    this.seenMessages = total;
    if (added) {
      this.newTurns.update(count => count + added);
    }
  }

  private runClientTool(started: ToolStarted): void {
    if (started.tool === 'check_scada_symbol') {
      const values = (typeof started.arguments === 'string' ? aiParse(started.arguments) : started.arguments) as {symbol?: string} | undefined;
      if (values?.symbol) {
        this.widgetCheck.checkScadaSymbol(values.symbol).subscribe(reason =>
          this.aiChat.resolveToolApproval({executionId: started.executionId, approved: true, reason}, {ignoreLoading: true, ignoreErrors: true}).subscribe());
      }
      return;
    }
    if (started.tool !== 'check_widget') {
      return;
    }
    const args = typeof started.arguments === 'string' ? this.parseArguments(started.arguments) : started.arguments as {widgetTypeId?: string};
    if (!args?.widgetTypeId) {
      return;
    }
    this.widgetCheck.check(args.widgetTypeId).subscribe(reason =>
      this.aiChat.resolveToolApproval({executionId: started.executionId, approved: true, reason}, {ignoreLoading: true, ignoreErrors: true}).subscribe());
  }

  private parseArguments(text: string): {widgetTypeId?: string} {
    try {
      return JSON.parse(text);
    } catch (e) {
      return null;
    }
  }

  private startAction(started: ToolStarted): void {
    if (isHiddenAiAction(started.tool) || this.isApprovalExecution(started.executionId)
      || this.messages().some(message => message.from === 'ACTION' && message.data.executionId === started.executionId)) {
      return;
    }
    const action: AiAction = {
      executionId: started.executionId,
      tool: started.tool,
      arguments: started.arguments,
      status: isKitCardTool(started.tool) ? 'SUCCESS' : 'RUNNING',
      startedAt: started.startedAt ?? Date.now(),
      ...(started.readOnly ? {readOnly: true} : {})
    };
    this.messages.update(list => [...list, {from: 'ACTION', data: action}]);
  }

  private openCreatedReportTemplate(tool: string | undefined, affected: EntityId[] | undefined): void {
    const chatId = this.chatId();
    const created = affected?.find(entity => entity.entityType === EntityType.REPORT_TEMPLATE);
    if (tool !== 'create_report_template' || !created || !chatId
      || this.panelService.clientContext()?.view?.type !== AiAssistantViewType.REPORT_TEMPLATE_LIST) {
      return;
    }
    this.panelService.carryChat(chatId);
    this.router.navigate(['/reporting/templates', created.id]);
  }

  private showProgress(progress: string): boolean {
    const running = [...this.messages()].reverse()
      .find(message => message.from === 'ACTION' && message.data.status === 'RUNNING' && PROGRESS_TOOLS.has(message.data.tool));
    if (running?.from !== 'ACTION') {
      return false;
    }
    const executionId = running.data.executionId;
    this.messages.update(list => list.map(message => message.from === 'ACTION' && message.data.executionId === executionId
      ? {from: 'ACTION', data: {...message.data, progress, stages: message.data.progress && message.data.progress !== progress
          ? [...(message.data.stages ?? []), message.data.progress] : message.data.stages}} : message));
    return true;
  }

  private thinkingHeadline(data: {headline?: string; tool?: string; arguments?: unknown} | undefined): string | undefined {
    return data?.tool ? aiActionText(this.translate, aiActionWords(data.tool, data.arguments), 'run') : undefined;
  }

  private openCreatedDashboard(tool: string | undefined, affected: EntityId[] | undefined): void {
    const chatId = this.chatId();
    const created = affected?.find(entity => entity.entityType === EntityType.DASHBOARD);
    const view = this.panelService.clientContext()?.view?.type ?? aiPageView((this.router.url || '/').split(/[?#]/)[0]);
    if (tool !== 'create_dashboard' || !created || !chatId
      || (view !== AiAssistantViewType.DASHBOARD_LIST && view !== AiAssistantViewType.DASHBOARD_GROUP_LIST)) {
      return;
    }
    this.panelService.carryChat(chatId);
    this.router.navigate(['/dashboards', created.id]);
  }

  private openCreatedWidget(tool: string | undefined, affected: EntityId[] | undefined): void {
    const chatId = this.chatId();
    const created = affected?.find(entity => entity.entityType === EntityType.WIDGET_TYPE);
    const view = this.panelService.clientContext()?.view?.type;
    if ((tool !== 'create_widget' && tool !== 'build_widget') || !created || !chatId
      || (view !== AiAssistantViewType.WIDGET_TYPE_LIST && view !== AiAssistantViewType.NEW_WIDGET_TYPE)) {
      return;
    }
    this.panelService.carryChat(chatId);
    this.router.navigate(['/resources/widgets-library/widget-types', created.id]);
  }

  private openCreatedScadaSymbol(tool: string | undefined, args: unknown, result: string | undefined): void {
    const chatId = this.chatId();
    const view = this.panelService.clientContext()?.view?.type ?? aiPageView((this.router.url || '/').split(/[?#]/)[0]);
    const values = (aiParse(args) ?? {}) as {symbol?: string};
    if ((tool !== 'build_scada_symbol' && tool !== 'create_scada_symbol') || values.symbol || !chatId || !result?.startsWith('OK: ')
      || (view !== AiAssistantViewType.SCADA_SYMBOL_LIST && view !== AiAssistantViewType.SCADA_SYMBOL)) {
      return;
    }
    const link = (aiParse(result.slice(4)) as {link?: string} | undefined)?.link;
    const path = /^tb-image;\/api\/images\/((?:system|tenant)\/[^/?#]+)$/.exec(link ?? '')?.[1];
    if (!path) {
      return;
    }
    this.panelService.carryChat(chatId);
    this.router.navigate(['/resources/scada-symbols', ...path.split('/')]);
  }

  private leaveDeletedScadaSymbol(tool: string | undefined, args: unknown): void {
    const chatId = this.chatId();
    const values = (aiParse(args) ?? {}) as {targetType?: string; targetId?: string};
    const shown = /^\/resources\/scada-symbols\/tenant\/([^/?#]+)/.exec(this.router.url || '')?.[1];
    if (tool !== 'delete' || values.targetType !== 'IMAGE' || !chatId || !shown) {
      return;
    }
    const deleted = (values.targetId ?? '').trim().replace(/^tb-image;/, '').split('/').pop();
    if (deleted !== decodeURIComponent(shown)) {
      return;
    }
    this.panelService.carryChat(chatId);
    this.router.navigate(['/resources/scada-symbols']);
  }

  private emitUpdated(entities: EntityId[]): void {
    if (entities.length) {
      this.panelService.emitUpdatedData(entities);
    }
  }

  private applySideEffects(executionId: string, tool: string | undefined, args: unknown): void {
    if (!tool || this.appliedEffects.has(executionId)) {
      return;
    }
    const values = (aiParse(args) ?? {}) as {target?: string; locale?: string; menuId?: string; targetType?: string; targetId?: string};
    switch (tool) {
      case 'save_white_labeling': {
        const target = values.target === 'LOGIN' ? 'LOGIN' : 'GENERAL';
        if (target === 'GENERAL') {
          this.whiteLabelingService.loadUserWhiteLabelingParams().subscribe();
        }
        this.panelService.emitWhiteLabelingSaved(target);
        break;
      }
      case 'save_mail_template':
        this.panelService.emitCustomizationSaved({kind: 'MAIL_TEMPLATES'});
        break;
      case 'save_custom_translation':
        if (values.locale && (values.locale === this.translate.currentLang || values.locale === this.translate.getDefaultLang())) {
          this.translate.currentLoader.getTranslation(values.locale).subscribe(translation =>
            this.translate.setTranslation(values.locale, translation, true));
        }
        this.panelService.emitCustomizationSaved({kind: 'TRANSLATION', locale: values.locale});
        break;
      case 'save_mobile_qr_code':
        this.panelService.emitCustomizationSaved({kind: 'MOBILE_QR_CODE'});
        break;
      case 'save_two_factor_settings':
        this.panelService.emitCustomizationSaved({kind: 'TWO_FACTOR'});
        break;
      case 'save_my_profile':
        this.applyOwnProfile();
        break;
      case 'save_mail_server':
        this.panelService.emitCustomizationSaved({kind: 'MAIL_SERVER'});
        break;
      case 'save_notification_preferences':
        this.panelService.emitCustomizationSaved({kind: 'ACCOUNT_NOTIFICATIONS'});
        break;
      case 'save_my_two_factor':
      case 'update_api_key':
        this.panelService.emitCustomizationSaved({kind: 'ACCOUNT_SECURITY'});
        break;
      case 'save_custom_menu':
      case 'delete':
        if (tool === 'delete' && values.targetType !== 'CUSTOM_MENU') {
          return;
        }
        this.customMenuService.loadCustomMenu(true).subscribe();
        this.panelService.emitCustomizationSaved({kind: 'MENU', menuId: values.menuId ?? values.targetId, deleted: tool === 'delete'});
        break;
      default:
        return;
    }
    this.appliedEffects.add(executionId);
  }

  private applyOwnProfile(): void {
    const userId = getCurrentAuthUser(this.store)?.userId;
    if (!userId) {
      return;
    }
    this.userService.getUser(userId, {ignoreLoading: true}).subscribe(user => {
      this.store.dispatch(new ActionAuthUpdateUserDetails({userDetails: {
          additionalInfo: {...user.additionalInfo},
          authority: user.authority,
          createdTime: user.createdTime,
          tenantId: user.tenantId,
          customerId: user.customerId,
          email: user.email,
          phone: user.phone,
          firstName: user.firstName,
          id: user.id,
          lastName: user.lastName,
          customMenuId: user.customMenuId
        }}));
      this.store.dispatch(new ActionSettingsChangeLanguage({userLang: user.additionalInfo?.lang || env.defaultLang, reload: false, ignoredLoad: false}));
      this.unitService.setUnitSystem(user.additionalInfo?.unitSystem);
      this.authService.refreshJwtToken(false);
      this.panelService.emitCustomizationSaved({kind: 'PROFILE'});
    });
  }

  private finishAction(finished: ToolFinished): void {
    this.toolDurations.update(map => ({...map, [finished.executionId]: finished.durationMs}));
    const known = this.messages().find(message => message.from === 'ACTION' && message.data.executionId === finished.executionId);
    if (known?.from === 'ACTION' && known.data.status !== 'RUNNING' && (known.data.result !== undefined || !isKitCardTool(known.data.tool))) {
      return;
    }
    if (finished.status === 'SUCCESS') {
      const started = this.messages().find(message => message.from === 'ACTION' && message.data.executionId === finished.executionId);
      if (started?.from === 'ACTION') {
        this.applySideEffects(finished.executionId, started.data.tool, started.data.arguments);
      }
    }
    if (finished.affectedEntities?.length) {
      this.emitUpdated(finished.affectedEntities);
    }
    this.messages.update(list => list.map(message => message.from === 'ACTION' && message.data.executionId === finished.executionId
      ? {from: 'ACTION', data: {...message.data, status: finished.status, durationMs: finished.durationMs, result: finished.result,
          affectedEntities: finished.affectedEntities}}
      : message));
    const prompts = this.messages().some(message => message.from === 'ACTION' && message.data.executionId === finished.executionId
      && isKitCardTool(message.data.tool));
    if (!prompts && !this.messages().some(message => message.from === 'ACTION' && message.data.status === 'RUNNING')) {
      this.setWork('going-through-results', true);
    }
  }

  private isApprovalExecution(executionId: string): boolean {
    return this.messages().some(message => message.from === 'APPROVAL' && message.data.executionId === executionId);
  }

  private stopRunningActions(): void {
    if (this.messages().some(message => message.from === 'ACTION' && message.data.status === 'RUNNING')) {
      this.messages.update(list => list.map(message => message.from === 'ACTION' && message.data.status === 'RUNNING'
        ? {from: 'ACTION', data: {...message.data, status: 'STOPPED', durationMs: Date.now() - message.data.startedAt}}
        : message));
    }
  }

  private setWork(moment: AiWorkMoment, restart = false): void {
    if (restart || this.work()?.moment !== moment) {
      this.work.set({moment, since: Date.now()});
    }
  }

  private closeWaitingCards(): string[] {
    const map = this.completedExecutions();
    const waiting = Object.keys(map).filter(id => map[id]?.approvalStatus === ToolApprovalResult.TIMEOUT);
    if (waiting.length) {
      this.completedExecutions.set({...map, ...Object.fromEntries(waiting.map(id => [id, {...map[id], approvalStatus: ToolApprovalResult.DENIED}]))});
    }
    return waiting;
  }

  private reopenWaitingCards(ids: string[]): void {
    if (!ids.length) {
      return;
    }
    this.completedExecutions.update(map => ({...map, ...Object.fromEntries(ids.filter(id => map[id])
      .map(id => [id, {...map[id], approvalStatus: ToolApprovalResult.TIMEOUT}]))}));
  }

  private handleToolApproval(event: ToolExecutionRequestedEvent): void {
    if (!event.data.needsApproval) {
      return;
    }
    const id = event.data.executionId;
    if (this.messages().some(message => message.from === 'APPROVAL' && message.data.executionId === id)) {
      if (this.completedExecutions()[id]?.approvalStatus !== ToolApprovalResult.TIMEOUT) {
        return;
      }
      this.completedExecutions.update(map => {
        const {[id]: _, ...rest} = map;
        return rest;
      });
      this.messages.update(list => list.map(message => message.from === 'APPROVAL' && message.data.executionId === id
        ? {from: 'APPROVAL', data: event.data} : message));
      return;
    }
    this.messages.update(list => [...list, {from: 'APPROVAL', data: event.data}]);
  }

  private showHistory(messages: ChatMessage[]): void {
    const completed: Record<string, ToolExecutionResult> = {};
    for (const message of messages) {
      const result = message.from === 'APPROVAL' ? (message as ApprovalChatMessage).result : undefined;
      if (result) {
        completed[result.executionId] = result;
      }
    }
    this.completedExecutions.set(completed);
    this.resetLogPosition(messages.length);
    this.messages.set(messages);
  }

  private resetLogPosition(seen: number): void {
    this.atEnd.set(true);
    this.scrolled.set(false);
    this.newTurns.set(0);
    this.seenMessages = seen;
  }

  private appendDelta(text: string): void {
    this.watchStreamPause();
    const last = this.messages()[this.messages().length - 1];
    if (last?.from === 'AI' && last.streaming) {
      this.messages.update(list => [...list.slice(0, -1), {...last, content: last.content + text}]);
      return;
    }
    this.work.set(undefined);
    this.messages.update(list => [...list, {from: 'AI', content: text, streaming: true, time: Date.now()}]);
  }

  private watchStreamPause(): void {
    clearTimeout(this.streamPauseTimer);
    this.streamPaused.set(false);
    const lastDelta = Date.now();
    this.streamPauseTimer = setTimeout(() => {
      const last = this.messages()[this.messages().length - 1];
      if (this.loading() && last?.from === 'AI' && last.streaming) {
        this.work.set({moment: 'preparing-next-step', since: lastDelta});
        this.streamPaused.set(true);
      }
    }, AiChatComponent.STREAM_PAUSE_MS);
  }

  private withoutStreaming(list: ChatMessage[]): ChatMessage[] {
    const last = list[list.length - 1];
    return last?.from === 'AI' && last.streaming ? list.slice(0, -1) : list;
  }

  private endStreaming(list: ChatMessage[]): ChatMessage[] {
    const last = list[list.length - 1];
    return last?.from === 'AI' && last.streaming ? [...list.slice(0, -1), {...last, streaming: false}] : list;
  }

  private dropRunningReply(): void {
    this.messages.update(list => {
      const lastUser = list.map(message => message.from).lastIndexOf('USER');
      return lastUser >= 0 ? list.slice(0, lastUser + 1) : list;
    });
  }

  private cancelActiveMessage(): void {
    this.messageCancelled = true;
    this.reconnectPending = false;
    this.cancelMessage$.next();
    this.stopLoading();
    this.promptInput?.reset();
  }

  private startLoading(): void {
    this.loading.set(true);
    this.setWork('reading-request');
    this.chats.setReplying(this.replyingChatId, false);
    this.replyingChatId = this.chatId();
    this.chats.setReplying(this.replyingChatId, true);
  }

  private stopReconnecting(): void {
    this.messageCancelled = true;
    this.reconnectPending = false;
    this.cancelMessage$.next();
    this.stopLoading();
    this.clearPassingNotice();
    this.messages.update(list => [...this.endStreaming(list),
      {from: 'AI', content: this.translate.instant('ai-assistant.stopped'), status: 'STOPPED', time: Date.now()}]);
  }

  private endTurnStream(): void {
    if (!this.reconnectPending) {
      this.stopLoading();
    }
    this.reloadIfCardAnswered();
  }

  private reloadIfCardAnswered(): void {
    const chatId = this.reloadAfterTurn;
    this.reloadAfterTurn = null;
    if (chatId) {
      this.reloadCardAnswered(chatId);
    }
  }

  private reloadCardAnswered(chatId: string): void {
    setTimeout(() => {
      if (!chatId || this.shownChatId !== chatId) {
        return;
      }
      if (this.loading()) {
        this.reloadAfterTurn = chatId;
        return;
      }
      this.reload();
      this.setNotice('info', 'task_alt', 'card-answered', AiChatComponent.NOTICE_MS);
    });
  }

  private startReconnecting(): void {
    if (!this.loading()) {
      this.startLoading();
    }
    this.setWork('reconnecting');
  }

  private stopLoading(): void {
    if (this.loading()) {
      this.chats.refresh().subscribe({error: () => {}});
    }
    this.loading.set(false);
    this.stopping.set(false);
    this.work.set(undefined);
    clearTimeout(this.streamPauseTimer);
    this.streamPaused.set(false);
    this.stopRunningActions();
    this.chats.setReplying(this.replyingChatId, false);
    this.replyingChatId = undefined;
  }

  private isConnectionLost(error: any): boolean {
    return error instanceof HttpErrorResponse && error.status === 0;
  }

  private isServiceUnavailable(event: any): boolean {
    return event?.event === 'error' && event.data?.reason === AiChatComponent.UNAVAILABLE_REASON;
  }

  private showErrorMessage(error: any, fallbackKey?: string): void {
    if (fallbackKey) {
      this.showErrorToast(this.serverReason(error) ?? this.translate.instant(fallbackKey));
      return;
    }
    const responseType = isNotEmptyStr(error?.error) ? 'text' : undefined;
    this.showErrorToast(parseHttpErrorMessage(error, this.translate, responseType, this.sanitizer).message);
  }

  private setNoticeText(kind: AiNotice['kind'], icon: string, text: string): void {
    clearTimeout(this.noticeTimer);
    this.notice.set({kind, icon, text});
  }

  private setNotice(kind: AiNotice['kind'], icon: string, key: string, hideAfter?: number, renew = false): void {
    clearTimeout(this.noticeTimer);
    const notice: AiNotice = {kind, icon, key, renew, text: this.translate.instant('ai-assistant.notice.' + key)};
    this.notice.set(notice);
    if (hideAfter) {
      this.noticeTimer = setTimeout(() => {
        if (this.notice() === notice) {
          this.notice.set(null);
        }
      }, hideAfter);
    }
  }

  private endSendTry(): void {
    this.sendTry = false;
    if (this.sendingAgain()) {
      this.notice.set(null);
    }
  }

  private clearPassingNotice(): void {
    if (this.notice()?.kind !== 'block') {
      clearTimeout(this.noticeTimer);
      this.notice.set(null);
    }
  }

  private ranSteps(): boolean {
    const messages = this.messages();
    const last = messages.map(message => message.from).lastIndexOf('USER');
    return messages.slice(last + 1).some(message => message.from === 'ACTION' || message.from === 'APPROVAL');
  }

  private restoreMessage(userMessage: ChatMessage): void {
    this.messages.update(list => list.filter(message => message !== userMessage));
    this.restoreToComposer(userMessage as GeneralChatMessage);
  }

  private restoreLastPrompt(): void {
    const messages = this.messages();
    const last = messages.map(message => message.from).lastIndexOf('USER');
    if (last < 0) {
      return;
    }
    this.messages.set(messages.slice(0, last));
    this.restoreToComposer(messages[last] as GeneralChatMessage);
  }

  private restoreToComposer(message: GeneralChatMessage): void {
    const {content, resources} = message;
    if (this.planRunMessages.has(message) || !content && !resources?.length) {
      return;
    }
    setTimeout(() => {
      if (content && !this.promptInput?.message.value?.trim()) {
        this.promptInput?.setValue(content);
      }
      if (resources?.length) {
        this.promptInput?.restoreAttachments(resources);
      }
    });
  }

  private showErrorToast(message: string): void {
    this.showToast(message, 'error');
  }

  private showToast(message: string, type: 'error' | 'success'): void {
    this.store.dispatch(new ActionNotificationShow(aiToast(message, type, this.toastTarget())));
  }
}
