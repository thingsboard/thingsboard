// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { aiClockText, aiLocale } from '@home/components/ai/ai-text';
import { ChangeDetectionStrategy, ChangeDetectorRef, Component, ElementRef, EventEmitter, HostListener, inject, Input, OnChanges, OnDestroy, Output, SimpleChanges } from '@angular/core';
import { ActionChatMessage, AiQuestion, AiQuestionAnswer, ApprovalChatMessage, ChatMessage, GeneralChatMessage } from '@shared/models/solution-creator.models';
import { ClipboardService } from 'ngx-clipboard';
import { Observable, of } from 'rxjs';
import { catchError, shareReplay } from 'rxjs/operators';
import { TranslateService } from '@ngx-translate/core';
import {
  ANSWER_PROBLEMS,
  AnswerProblem,
  AnswerRating,
  ApprovalResult,
  aiQuoteOf,
  ToolExecutionRequested,
  ToolApprovalResult,
  ToolExecutionResult
} from '@shared/models/ai-chat.models';
import {
  aiConnectionCheckOf,
  AiHandOver,
  aiHandOverOf,
  AiHandOverStep,
  aiPlanOf,
  AiPlanProgress,
  aiPlanProgressOf,
  AiPlanStep,
  AiPrompt,
  aiPromptsOf,
  aiQuestionsOf,
  AiSource,
  aiSourcesOf,
  AiWorkState,
  ASK_USER_TOOL,
  CHECK_CONNECTION_TOOL,
  CITE_SOURCES_TOOL,
  HAND_OVER_TOOL,
  AiAction,
  aiGroupableRead,
  isHiddenAiAction,
  isKitCardTool,
  aiPlanStatus,
  PROPOSE_PLAN_TOOL,
  SUGGEST_PROMPTS_TOOL,
  UPDATE_PLAN_TOOL
} from '@home/components/ai/ai-action.models';
import { AiPlanRun } from '@home/components/ai/ai-plan.component';
import { aiRecordKey, AiShownRecords, aiShownRecordsOf, SHOW_RECORDS_TOOL } from '@home/components/ai/ai-record.models';
import { AiCardAction } from '@home/components/ai/ai-card-actions.component';
import { decorateSections } from '@home/components/ai/ai-disclosure.component';
import { AiFile, aiFileMark, aiFileName, aiFileOf, AiMadeFile, aiMadeFileOf, FILE_MAKING_TOOLS, WRITE_FILE_TOOL } from '@home/components/ai/ai-file.models';
import { MatDialog } from '@angular/material/dialog';
import { AiResourceService } from '@core/http/ai-resource.service';
import {
  AiAttachmentPreviewDialogComponent,
  AiAttachmentPreviewDialogData
} from '@home/components/ai/ai-attachment-preview-dialog.component';
import { aiAnswersOf, aiAnswersPrompt } from '@home/components/ai/ai-question.component';
import { EntityId } from '@shared/models/id/entity-id';

export interface AnswerRatingEvent {
  index: number;
  rating: AnswerRating;
}

export interface AnswerReportEvent {
  index: number;
  problem: AnswerProblem;
  comment?: string;
}
import { aiFenceMeta, announceCopied, decorateCodeBlocks, decorateLinkLines, decorateTables, fileLanguage } from '@home/components/ai/ai-code-block';
import { aiHandOverWatchEnd, AiHandOverWait, AiHandOverWatchEnd, aiSaveHandOverWatchEnd } from '@home/components/ai/ai-hand-over.component';
import { aiDetailNames, AiDetailNames } from '@home/components/ai/ai-action-detail.models';
import { decorateFileChips, decorateHints, decorateLinks, decorateReferences, decorateSeverities, decorateValues } from '@home/components/ai/ai-references';
import { AlarmSeverity, alarmSeverityTranslations } from '@shared/models/alarm.models';
import { Router } from '@angular/router';
import { AI_LINK_ACTIONS, aiLinkActionOf, decorateLinkActions } from '@home/components/ai/ai-link-actions';

const SOLUTION_STEP_TOOLS = ['create_solution', 'install_solution'];

interface AiDockRow {
  kind: 'hand' | 'plan';
  index: number;
  text: string;
  state: 'listen' | 'stopped' | 'run' | 'idle';
  count?: string;
  canTest?: boolean;
}

const INTENT_EVENTS = ['wheel', 'touchstart', 'touchmove', 'touchend', 'keydown', 'pointerdown'];

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tb-ai-chat-messages',
  templateUrl: './ai-chat-messages.component.html',
  styleUrls: ['./ai-chat-messages.component.scss'],
  standalone: false
})
export class AiChatMessagesComponent implements OnChanges, OnDestroy {

  @Input() messages: ChatMessage[] = [];
  @Input() loading = false;
  @Input() additionalStyles: string[];
  @Input() completedExecutions: Record<string, ToolExecutionResult> = {};

  @Input() toolDurations: Record<string, number> = {};
  @Input() autoApprove = false;
  @Input() planStarting = false;
  @Input() scrollContainer: HTMLElement;
  @Input() initialScroll: 'lastUserMessage' | 'bottom' = 'lastUserMessage';
  @Input() denyReasons: Record<string, string> = {};
  @Input() approvedByReply: ReadonlySet<string> = new Set();

  @Input() reopenedCards: Record<string, number> = {};
  @Input() work: AiWorkState | undefined;

  @Input() streamPaused = false;
  @Input() feedback = false;
  @Input() shownFile: string | null = null;

  latestFiles = new Map<string, AiFile>();

  readonly fileMark = aiFileMark;

  readonly fileName = aiFileName;

  shownFileName(): string | null {
    return this.shownFile ? Object.values(this.files).find(file => file.executionId === this.shownFile)?.name ?? null : null;
  }
  @Input() ghostFirst = false;

  detailNames: AiDetailNames = new Map();
  @Output() rate = new EventEmitter<AnswerRatingEvent>();
  @Output() chip = new EventEmitter<string>();
  @Output() report = new EventEmitter<AnswerReportEvent>();
  @Output() approvalAction = new EventEmitter<ApprovalResult>();
  @Output() answerLater = new EventEmitter<ApprovalResult>();
  @Output() editMessage = new EventEmitter<string>();
  @Output() resume = new EventEmitter<void>();
  @Output() dockShown = new EventEmitter<boolean>();
  @Output() listen = new EventEmitter<void>();
  @Output() deviceArrived = new EventEmitter<void>();
  @Input() slotTaken = false;
  testRequests: Record<string, number> = {};
  private sentTests: Record<string, boolean> = {};
  private watchEnds: Record<string, AiHandOverWatchEnd> = {};

  private readonly severityWord = (severity: string): string => this.translate.instant('alarm.severity-' + severity.toLowerCase());
  dock: AiDockRow | null = null;
  private madeUrls = new Map<string, Observable<string | null>>();
  dockVisible = false;
  dockBelow = false;
  private dockScroller: HTMLElement | null = null;
  private readonly placeDockOnScroll = () => this.placeDock();
  @Output() retry = new EventEmitter<void>();
  @Output() autoApproveRest = new EventEmitter<void>();
  @Output() runPlan = new EventEmitter<{run: AiPlanRun; steps: AiPlanStep[]}>();
  @Output() changePlan = new EventEmitter<void>();
  @Output() openFile = new EventEmitter<AiFile>();
  @Output() prompt = new EventEmitter<string>();
  @Output() stopWait = new EventEmitter<void>();

  @Output() compose = new EventEmitter<string>();
  @Output() answer = new EventEmitter<{message: string; secrets?: Record<string, string>; skipped?: boolean}>();
  @Output() resourceError = new EventEmitter<any>();

  waitApproval = false;

  actionRunning = false;

  runningLead = -1;

  readGroups: Record<number, AiAction[]> = {};

  groupedAway = new Set<number>();

  runningCount = 0;

  summaries: Record<number, EntityId[]> = {};
  prompts: {index: number; items: AiPrompt[]} | null = null;
  asking: {index: number; questions: AiQuestion[]} | null = null;
  retryIndex = -1;
  stoppedSteps: Record<number, number> = {};
  answersAt: Record<number, AiQuestionAnswer[]> = {};

  readonly skippedAnswers = new Set<string>();
  offerIndex = -1;
  streaming = false;
  files: Record<number, AiFile> = {};
  madeFiles: Record<number, AiMadeFile> = {};
  inCard = new Set<string>();
  private handledMadeFiles = new Set<string>();
  quotes: Record<number, {name: string; icon: string; from: number; to: number; message: string}> = {};
  sources: Record<number, AiSource[]> = {};

  records: Record<number, AiShownRecords[]> = {};

  made: Record<number, string[]> = {};
  plans: Record<number, {steps: AiPlanStep[]; progress: AiPlanProgress | null; gate: boolean; replacedAfter: number | null}> = {};
  handOvers: Record<number, {handOver: AiHandOver; wait: AiHandOverWait | null}> = {};
  waitsInCards = new Set<number>();
  private movedWaits = new Set<number>();
  waitAfterCard: Record<number, number> = {};

  private keptAsking = new Set<number>();

  dayLines: Record<number, string> = {};

  private unfolded = new Set<number>();

  private dayTimer: ReturnType<typeof setTimeout>;

  private static readonly PIN_TO_BOTTOM_MS = 1500;
  private static readonly USER_SCROLL_MS = 1000;
  private static readonly TURN_END_FOLLOW_MS = 10000;
  private static readonly COPIED_MS = 1500;
  private static readonly FOLD_LINES = 6;
  private static readonly FOLD_CHARS = 600;

  private releaseBottom: () => void;
  private releaseAsk: () => void;

  lastAnswerIndex = -1;

  readonly problems = ANSWER_PROBLEMS;

  reportingIndex = -1;

  reportProblem: AnswerProblem | null = null;

  copiedIndex = -1;

  private cd = inject(ChangeDetectorRef);
  private linkActions = inject(AI_LINK_ACTIONS, {optional: true}) ?? [];

  private copiedTimeout: ReturnType<typeof setTimeout>;

  constructor(private elementRef: ElementRef<HTMLElement>,
              private clipboard: ClipboardService,
              private translate: TranslateService,
              private router: Router,
              private dialog: MatDialog,
              private aiResourceService: AiResourceService) {}

  madeUrl(file: AiMadeFile): Observable<string | null> {
    let url = this.madeUrls.get(file.executionId);
    if (!url) {
      url = this.aiResourceService.getUrl(file.resource.id).pipe(catchError(() => of(null)), shareReplay(1));
      this.madeUrls.set(file.executionId, url);
    }
    return url;
  }

  openMadeFile(file: AiMadeFile): void {
    if (file.preview === 'image') {
      this.dialog.open<AiAttachmentPreviewDialogComponent, AiAttachmentPreviewDialogData>(AiAttachmentPreviewDialogComponent, {
        panelClass: ['tb-dialog', 'tb-ai-attachment-preview-dialog'],
        maxWidth: '92vw',
        data: {resource: file.resource}
      });
    } else {
      this.downloadMadeFile(file);
    }
  }

  private downloadRequestedFiles(): void {
    for (const file of Object.values(this.madeFiles)) {
      if (this.handledMadeFiles.has(file.executionId)) {
        continue;
      }
      this.handledMadeFiles.add(file.executionId);
      if (file.download && this.loading) {
        this.downloadMadeFile(file);
      }
    }
  }

  downloadMadeFile(file: AiMadeFile): void {
    this.aiResourceService.download(file.resource).subscribe({
      error: error => this.resourceError.emit(error)
    });
  }

  copyText(text: string, index: number): void {
    if (this.clipboard.copyFromContent(text)) {
      this.copiedIndex = index;
      announceCopied(this.translate.instant('ai-assistant.copied'));
      clearTimeout(this.copiedTimeout);
      this.copiedTimeout = setTimeout(() => {
        this.copiedIndex = -1;
        this.cd.markForCheck();
      }, AiChatMessagesComponent.COPIED_MS);
    }
  }

  decorationKey(message: ChatMessage): string {
    const general = message as GeneralChatMessage;
    return `${general.references?.length ?? 0}:${general.severities?.length ?? 0}:${general.readings?.length ?? 0}`;
  }

  decorateCode(answer: HTMLElement, message?: ChatMessage): void {
    decorateCodeBlocks(answer, this.translate, text => this.clipboard.copyFromContent(text));
    decorateTables(answer);
    decorateSections(answer, this.sectionScope(message));
    decorateReferences(answer, (message as GeneralChatMessage)?.references);
    decorateLinkLines(answer, this.translate, text => this.clipboard.copyFromContent(text));
    decorateLinks(answer, this.translate.instant('ai-assistant.opens-new-tab'));
    decorateLinkActions(answer, this.linkActions);
    decorateHints(answer);
    decorateValues(answer, (message as GeneralChatMessage)?.readings);
    decorateFileChips(answer, this.latestFiles, this.shownFileName());
    decorateSeverities(answer,
      severity => this.translate.instant(alarmSeverityTranslations.get(severity as AlarmSeverity) ?? severity));
  }

  private sectionScope(message?: ChatMessage): string {
    const general = message as GeneralChatMessage;
    return String(general?.time ?? '');
  }

  @HostListener('click', ['$event'])
  openInApp(event: MouseEvent): void {
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
      return;
    }
    const chip = (event.target as HTMLElement)?.closest<HTMLElement>('.agent .art-chip[data-file]');
    const chipFile = chip ? this.latestFiles.get(chip.dataset.file) : undefined;
    if (chipFile) {
      event.preventDefault();
      this.openFile.emit(chipFile);
      return;
    }
    const link = (event.target as HTMLElement)?.closest('.agent a[href]') as HTMLAnchorElement | null;
    if (!link || link.target === '_blank' || link.origin !== location.origin) {
      return;
    }
    event.preventDefault();
    const action = aiLinkActionOf(link, this.linkActions);
    if (action?.available()) {
      action.run();
      return;
    }
    this.router.navigateByUrl(link.pathname + link.search + link.hash);
  }

  @HostListener('keydown', ['$event'])
  pressLinkAction(event: KeyboardEvent): void {
    if (event.key !== ' ' || event.defaultPrevented || event.repeat) {
      return;
    }
    const link = (event.target as HTMLElement)?.closest<HTMLAnchorElement>('.agent a.k-link-act');
    if (link) {
      event.preventDefault();
      link.click();
    }
  }

  isFolded(index: number, content: string): boolean {
    return !this.unfolded.has(index) && (content.split('\n').length > AiChatMessagesComponent.FOLD_LINES || content.length > AiChatMessagesComponent.FOLD_CHARS);
  }

  unfold(index: number): void {
    this.unfolded.add(index);
  }

  withoutDoneMark(content: string): string {
    return (content ?? '').replace(/^\s*(✅|🛠️|🛠|🤔|💡|🛑)\s*/u, '');
  }

  copyAnswer(answer: HTMLElement, index: number): void {
    const text = (answer.querySelector<HTMLElement>('tb-markdown') ?? answer).innerText.trim();
    if (this.clipboard.copyFromContent(text)) {
      this.copiedIndex = index;
      announceCopied(this.translate.instant('ai-assistant.copied'));
      clearTimeout(this.copiedTimeout);
      this.copiedTimeout = setTimeout(() => {
        this.copiedIndex = -1;
        this.cd.markForCheck();
      }, AiChatMessagesComponent.COPIED_MS);
    }
  }

  toggleRating(index: number, current: string | undefined, rating: 'UP' | 'DOWN'): void {
    this.rate.emit({index, rating: current === rating ? 'NONE' : rating});
  }

  openReport(index: number): void {
    this.reportingIndex = index;
    this.reportProblem = null;
    setTimeout(() => this.revealReport());
  }

  private revealReport(): void {
    this.reveal(this.elementRef.nativeElement.querySelector<HTMLElement>('.k-report'));
  }

  private keepAskInView(): void {
    const ask = this.elementRef.nativeElement.querySelector<HTMLElement>('.ai.ask');
    if (!ask) {
      return;
    }
    this.releaseAsk?.();
    const scroller = this.scroller;
    const show = () => this.reveal(ask, 'auto');
    const observer = new ResizeObserver(show);
    observer.observe(this.elementRef.nativeElement);
    const release = () => {
      observer.disconnect();
      clearTimeout(timeout);
      scroller.removeEventListener('wheel', release);
      scroller.removeEventListener('touchstart', release);
      scroller.removeEventListener('keydown', release);
      scroller.removeEventListener('pointerdown', release);
      this.releaseAsk = undefined;
    };
    const timeout = setTimeout(release, AiChatMessagesComponent.PIN_TO_BOTTOM_MS);
    scroller.addEventListener('wheel', release, {passive: true});
    scroller.addEventListener('touchstart', release, {passive: true});
    scroller.addEventListener('keydown', release);
    scroller.addEventListener('pointerdown', release, {passive: true});
    this.releaseAsk = release;
    this.reveal(ask);
  }

  private reveal(report: HTMLElement | null, behavior: ScrollBehavior = 'smooth'): void {
    const scroller = report?.closest<HTMLElement>('.ai-chat-body') ?? (report ? this.scroller : null);
    if (!report || !scroller) {
      return;
    }
    const composer = scroller.querySelector<HTMLElement>('.ai-chat-composer');
    const cover = composer?.querySelector<HTMLElement>('.k-pill') ?? composer;
    const limit = Math.min(scroller.getBoundingClientRect().bottom, cover?.getBoundingClientRect().top ?? Infinity) - 12;
    const rect = report.getBoundingClientRect();
    const top = scroller.getBoundingClientRect().top + 12;
    const overflow = Math.min(rect.bottom - limit, rect.top - top);
    if (overflow > 0) {
      scroller.scrollBy({top: overflow, behavior: this.motion(behavior)});
    }
  }

  closeReport(): void {
    this.reportingIndex = -1;
    this.reportProblem = null;
  }

  sendReport(index: number, comment: string): void {
    if (!this.reportProblem) {
      return;
    }
    const words = comment.trim();
    this.report.emit(words ? {index, problem: this.reportProblem, comment: words} : {index, problem: this.reportProblem});
    this.closeReport();
  }

  fullTime(time: number): string {
    const zone = Intl.DateTimeFormat().resolvedOptions().timeZone;
    const text = new Intl.DateTimeFormat(undefined, {
      weekday: 'long', day: 'numeric', month: 'long', year: 'numeric', hour: '2-digit', minute: '2-digit', second: '2-digit'
    }).format(time);
    return zone ? `${text} (${zone})` : text;
  }

  getApprovalData(msg: ApprovalChatMessage): ToolExecutionRequested {
    return msg.data;
  }

  denyReasonOf(msg: ApprovalChatMessage): string | undefined {
    return this.completedExecutions[msg.data.executionId]?.reason ?? this.denyReasons[msg.data.executionId];
  }

  getCompletedExecution(msg: ApprovalChatMessage): ToolExecutionResult | undefined {
    return this.completedExecutions[msg.data.executionId];
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes.loading && !changes.loading.firstChange && changes.loading.previousValue && !changes.loading.currentValue
      && !changes.messages?.firstChange && this.shouldFollow()) {
      setTimeout(() => this.followTurnEnd(), 0);
    }
    if (changes.slotTaken && !changes.slotTaken.firstChange) {
      setTimeout(() => this.placeDock());
    }
    if (changes.messages) {
      this.refreshDayLines();
      this.detailNames = aiDetailNames(this.messages as Array<{from: string; data?: any; references?: Array<{id: string; name: string; entityType: string}>}>, this.detailNames);
    }
    if (changes.messages || changes.completedExecutions || changes.loading || changes.autoApprove || changes.denyReasons || changes.approvedByReply) {
      this.offerIndex = this.findOffer();
    }
    if (changes.denyReasons || changes.approvedByReply) {
      this.waitApproval = !this.autoApprove && this.hasPendingApproval();
    }
    if (changes.shownFile) {
      const shown = this.shownFileName();
      this.elementRef.nativeElement.querySelectorAll('.art-chip[data-file]').forEach((chip: HTMLElement) => {
        chip.classList.toggle('on', chip.dataset.file === shown);
        chip.setAttribute('aria-pressed', String(chip.dataset.file === shown));
      });
    }
    if (changes.messages || changes.completedExecutions || changes.loading) {
      this.summaries = this.findSummaries();
      this.prompts = this.findPrompts();
      const asked = this.asking?.index;
      this.asking = this.findAsking();
      if (this.asking && this.asking.index !== asked && !changes.messages?.firstChange) {
        setTimeout(() => this.keepAskInView());
      }
      this.plans = this.findPlans();
      this.handOvers = this.findHandOvers();
      this.dock = this.findDock();
      this.followDock();
      this.files = this.findFiles();
      this.latestFiles = new Map(Object.values(this.files).map(file => [file.name, file]));
      this.madeFiles = this.findMadeFiles();
      this.inCard = this.placeFiles();
      this.downloadRequestedFiles();
      this.quotes = this.findQuotes();
      this.sources = this.findSources();
      this.records = this.findRecords();
      this.made = {};
      Object.entries(this.records).forEach(([index, shown]) => {
        const entities = this.summaries[Number(index)];
        if (!entities?.length) {
          return;
        }
        const keys = new Set(shown.flatMap(item => item.refs.map(aiRecordKey)));
        this.made[Number(index)] = entities.map(entity => `${entity.entityType}:${entity.id}`);
        const rest = entities.filter(entity => !keys.has(`${entity.entityType}:${entity.id}`));
        if (rest.length) {
          this.summaries[Number(index)] = rest;
        } else {
          delete this.summaries[Number(index)];
        }
      });
      this.answersAt = this.findAnswers();
      this.retryIndex = this.findRetry();
      this.stoppedSteps = this.findStoppedSteps();
    }
    if (changes.messages) {
      this.lastAnswerIndex = this.findLastAnswerIndex();
      const tail = this.messages[this.messages.length - 1];
      this.streaming = tail?.from === 'AI' && !!tail.streaming;
      const running = this.messages.map((message, index) => message.from === 'ACTION' && message.data.status === 'RUNNING' ? index : -1)
        .filter(index => index >= 0);
      this.actionRunning = running.length > 0;
      this.runningLead = running.length ? running[0] : -1;
      this.runningCount = running.length;
      this.findReadGroups();
      this.waitApproval = !this.autoApprove && this.hasPendingApproval();
      if (changes.messages.firstChange) {
        if (this.initialScroll === 'bottom') {
          this.pinToBottom();
        } else {
          setTimeout(() => this.scrollToLastUserMessage(), 0);
        }
        return;
      }
      const prevMsgs = changes.messages.previousValue as ChatMessage[];
      const prevLastMsg = prevMsgs?.[prevMsgs.length - 1];
      const msgs = changes.messages.currentValue as ChatMessage[];
      const lastMsg = msgs[msgs.length - 1];
      if (lastMsg?.from === 'USER') {
        this.following = true;
      }
      const wasNearBottom = this.shouldFollow();
      if (this.autoApprove) {
        if (wasNearBottom) {
          setTimeout(() => this.scrollToBottom('auto'), 0);
        }
      } else if (lastMsg?.from === 'USER') {
        setTimeout(() => this.scrollToBottom('smooth'), 0);
      } else if (lastMsg?.from === 'AI') {
        if (prevLastMsg?.from === 'USER' && wasNearBottom) {
          setTimeout(() => this.scrollToLastUserMessage(), 0);
        } else if (wasNearBottom && prevLastMsg?.from !== 'USER') {
          setTimeout(() => this.scrollToLastAiMessage(), 0);
        }
      } else if (lastMsg?.from === 'ACTION') {
        if (wasNearBottom) {
          setTimeout(() => this.scrollToBottom('smooth'), 0);
        }
      } else if (lastMsg?.from === 'APPROVAL' && this.waitApproval) {
        if (wasNearBottom) {
          setTimeout(() => this.revealLastApproval(), 0);
        }
      } else if (lastMsg?.from === 'APPROVAL') {
        if (prevLastMsg?.from === 'USER' && wasNearBottom) {
          setTimeout(() => this.scrollToLastUserMessage(), 0);
        } else if (wasNearBottom && prevLastMsg?.from !== 'USER') {
          setTimeout(() => this.scrollToLastAiMessage(), 0);
        }
      }
    }
  }

  keepAsking(): void {
    this.keptAsking.add(this.turnStart(this.offerIndex));
    this.offerIndex = -1;
  }

  private findOffer(): number {
    const last = this.messages.length - 1;
    const pending = this.messages[last];
    if (this.autoApprove || pending?.from !== 'APPROVAL' || !pending.data.needsApproval || pending.data.autoApproved
      || this.approvalResult(pending) || this.denyReasons[pending.data.executionId] || this.approvedByReply.has(pending.data.executionId)) {
      return -1;
    }
    const start = this.turnStart(last);
    if (this.keptAsking.has(start)) {
      return -1;
    }
    const approvedBefore = this.messages.slice(start + 1, last).some(message => message.from === 'APPROVAL'
      && !message.data.autoApproved && this.approvalResult(message)?.approvalStatus === ToolApprovalResult.APPROVED);
    return approvedBefore ? last : -1;
  }

  private approvalResult(message: ApprovalChatMessage): ToolExecutionResult | undefined {
    return this.completedExecutions[message.data.executionId] ?? message.result;
  }

  private turnStart(index: number): number {
    for (let i = index; i >= 0; i--) {
      if (this.messages[i].from === 'USER') {
        return i;
      }
    }
    return -1;
  }

  private answeredApprovals = new Set<string>();

  private isAnswered(message: ApprovalChatMessage): boolean {
    const executionId = message.data?.executionId;
    return !!message.result || this.answeredApprovals.has(executionId) || !!this.completedExecutions?.[executionId]
      || this.approvedByReply.has(executionId) || !!this.denyReasons[executionId];
  }

  private hasPendingApproval(): boolean {
    return this.messages.slice(this.turnStart(this.messages.length - 1) + 1).some(message => message.from === 'APPROVAL'
      && message.data.needsApproval && !message.data.autoApproved && !this.isAnswered(message));
  }

  approval($event: ApprovalResult) {
    this.answeredApprovals.add($event.executionId);
    this.waitApproval = !this.autoApprove && this.hasPendingApproval();
    this.approvalAction.emit($event);
  }

  private refreshDayLines(): void {
    const lines: Record<number, string> = {};
    let previous: string | undefined;
    let first = true;
    this.messages.forEach((message, index) => {
      const time = (message as {time?: number}).time;
      if (!time) {
        return;
      }
      const day = new Date(time).toDateString();
      if (!first && day !== previous) {
        lines[index] = this.dayLabel(time);
      }
      previous = day;
      first = false;
    });
    this.dayLines = lines;
    clearTimeout(this.dayTimer);
    const midnight = new Date();
    midnight.setHours(24, 0, 1, 0);
    this.dayTimer = setTimeout(() => this.refreshDayLines(), midnight.getTime() - Date.now());
  }

  private dayLabel(time: number): string {
    const date = new Date(time);
    const today = new Date();
    today.setHours(0, 0, 0, 0);
    const day = new Date(date);
    day.setHours(0, 0, 0, 0);
    const days = Math.round((today.getTime() - day.getTime()) / 86_400_000);
    if (days === 0) {
      return this.translate.instant('ai-assistant.today');
    }
    if (days === 1) {
      return this.translate.instant('ai-assistant.yesterday');
    }
    const options: Intl.DateTimeFormatOptions = days > 1 && days <= 6
      ? {weekday: 'long', day: 'numeric', month: 'long'}
      : date.getFullYear() === today.getFullYear() ? {day: 'numeric', month: 'long'} : {day: 'numeric', month: 'long', year: 'numeric'};
    return new Intl.DateTimeFormat(aiLocale(this.translate.currentLang), options).format(date).replace(',', '');
  }

  private findSummaries(): Record<number, EntityId[]> {
    const summaries: Record<number, EntityId[]> = {};
    let entities: EntityId[] = [];
    let seen = new Set<string>();
    let lastAi = -1;
    const close = (finished: boolean) => {
      if (finished && lastAi >= 0 && entities.length) {
        summaries[lastAi] = entities;
      }
      entities = [];
      seen = new Set<string>();
      lastAi = -1;
    };
    const add = (ids?: EntityId[]) => (ids ?? []).forEach(id => {
      const key = `${id.entityType}:${id.id}`;
      if (!seen.has(key)) {
        seen.add(key);
        entities.push(id);
      }
    });
    let tested = false;
    this.messages.forEach((message, index) => {
      switch (message.from) {
        case 'USER':
          close(true);
          tested = false;
          break;
        case 'APPROVAL':
          add((this.completedExecutions[message.data.executionId] ?? message.result)?.affectedEntities);
          break;
        case 'ACTION':
          if (message.data.tool === CHECK_CONNECTION_TOOL) {
            if (tested) {
              close(true);
            }
            const check = message.data.status === 'RUNNING' ? null : aiConnectionCheckOf(message.data.result);
            tested = !!check?.test && !check.dataArriving;
          }
          if (!SOLUTION_STEP_TOOLS.includes(message.data.tool)) {
            add(message.data.affectedEntities);
          }
          break;
        case 'AI':
          lastAi = index;
          break;
      }
    });
    close(!this.loading);
    return summaries;
  }

  private findReadGroups(): void {
    const groups: Record<number, AiAction[]> = {};
    const away = new Set<number>();
    const turns: number[][] = [[]];
    this.messages.forEach((message, index) => {
      if (message.from === 'USER') {
        turns.push([]);
      }
      turns[turns.length - 1].push(index);
    });
    for (const turn of turns) {
      const answered = turn.some(index => this.messages[index].from === 'AI' && !(this.messages[index] as GeneralChatMessage).streaming
        && turn.indexOf(index) === turn.length - 1);
      let lead = -1;
      for (const index of turn) {
        const message = this.messages[index];
        const action = message.from === 'ACTION' ? (message as ActionChatMessage).data : null;
        if (action && isHiddenAiAction(action.tool)) {
          continue;
        }
        if (action && this.isListedAction(message, index) && aiGroupableRead(action)) {
          if (lead >= 0) {
            groups[lead].push(action);
            away.add(index);
          } else {
            lead = index;
            groups[lead] = [action];
          }
          continue;
        }
        if (!answered || message.from === 'USER' || message.from === 'AI') {
          lead = -1;
        }
      }
    }
    Object.keys(groups).forEach(key => {
      if (groups[Number(key)].length < 2) {
        delete groups[Number(key)];
      }
    });
    this.readGroups = groups;
    this.groupedAway = away;
  }

  isListedAction(message: ChatMessage, index = -1): boolean {
    return message.from === 'ACTION' && !isKitCardTool(message.data.tool) && !isHiddenAiAction(message.data.tool)
      && !(index >= 0 && (this.waitsInCards.has(index) || this.movedWaits.has(index)));
  }

  answerQuestions(answers: AiQuestionAnswer[]): void {
    this.answer.emit(aiAnswersPrompt(answers));
  }

  skipQuestions(answers: AiQuestionAnswer[]): void {
    const prompt = aiAnswersPrompt(answers);
    this.skippedAnswers.add(prompt.message);
    this.answer.emit({...prompt, skipped: true});
  }

  failText(index: number, message: GeneralChatMessage): string {
    let steps = false;
    for (let i = index - 1; i >= 0 && this.messages[i].from !== 'USER'; i--) {
      if (this.messages[i].from === 'APPROVAL' || (this.messages[i].from === 'ACTION' && this.isListedAction(this.messages[i] as ActionChatMessage))) {
        steps = true;
        break;
      }
    }
    const reason = message.failure?.reason;
    const words = reason === 'TIMED_OUT' || reason === 'MODEL_ERROR' || reason === 'CREDITS_USED_UP' ? [this.translate.instant('ai-assistant.failed.reason.' + reason)] : [];
    words.push(this.translate.instant(steps ? 'ai-assistant.failed.steps-done' : 'ai-assistant.failed.nothing-changed'));
    return words.join(' ');
  }

  clockText(time?: number): string {
    return aiClockText(time, this.translate.currentLang);
  }

  stoppedText(index: number, content: string): string {
    const steps = this.stoppedSteps[index];
    if (steps === undefined) {
      return content;
    }
    return steps ? this.translate.instant('ai-assistant.stopped-after', {count: steps}) : this.translate.instant('ai-assistant.stopped-before');
  }

  private findRetry(): number {
    if (this.loading) {
      return -1;
    }
    for (let i = this.messages.length - 1; i >= 0; i--) {
      const message = this.messages[i];
      if (message.from === 'USER' || (message as GeneralChatMessage).status === 'INCOMPLETE' || !this.retry.observed) {
        return -1;
      }
      if (message.from === 'ACTION' && this.isListedAction(message)) {
        return message.data.status === 'FAILURE' ? i : -1;
      }
    }
    return -1;
  }

  private findStoppedSteps(): Record<number, number> {
    const steps: Record<number, number> = {};
    let done = 0;
    this.messages.forEach((message, index) => {
      if (message.from === 'USER') {
        done = 0;
      } else if (message.from === 'ACTION' && this.isListedAction(message) && message.data.status === 'SUCCESS') {
        done++;
      } else if (message.from === 'APPROVAL' && (this.completedExecutions[message.data.executionId] ?? message.result)?.executionStatus === 'SUCCESS') {
        done++;
      } else if ((message as GeneralChatMessage).status === 'STOPPED') {
        steps[index] = done;
      }
    });
    return steps;
  }

  private findAsking(): {index: number; questions: AiQuestion[]} | null {
    if (this.loading) {
      return null;
    }
    for (let i = this.messages.length - 1; i >= 0; i--) {
      const message = this.messages[i];
      if (message.from === 'USER') {
        return null;
      }
      if (message.from === 'ACTION' && message.data.tool === ASK_USER_TOOL) {
        const questions = aiQuestionsOf(message.data.arguments, this.severityWord);
        return questions.length ? {index: i, questions} : null;
      }
    }
    return null;
  }

  private findRecords(): Record<number, AiShownRecords[]> {
    const records: Record<number, AiShownRecords[]> = {};
    let answer = -1;
    let pending: AiShownRecords[] = [];
    const place = () => {
      if (pending.length && answer >= 0) {
        records[answer] = [...(records[answer] ?? []), ...pending];
        pending = [];
      }
    };
    this.messages.forEach((message, index) => {
      if (message.from === 'USER') {
        place();
        answer = -1;
        pending = [];
      } else if (message.from === 'AI' && !message.status) {
        answer = index;
        place();
      } else if (message.from === 'ACTION' && message.data.tool === SHOW_RECORDS_TOOL && message.data.status !== 'FAILURE') {
        const shown = aiShownRecordsOf(message.data.arguments);
        if (shown) {
          pending.push(shown);
        }
        place();
      }
    });
    return records;
  }

  offerActions(): AiCardAction[] {
    return [
      {id: 'approve-rest', icon: 'bolt', label: this.translate.instant('ai-assistant.offer.approve-rest')},
      {id: 'keep-asking', quiet: true, label: this.translate.instant('ai-assistant.offer.keep-asking')}
    ];
  }

  offerAct(id: string): void {
    if (id === 'approve-rest') {
      this.autoApproveRest.emit();
    } else {
      this.keepAsking();
    }
  }

  listenAgain(): void {
    this.listen.emit();
  }

  chipActions(chips: Array<{id: string; label: string; icon?: string}>): AiCardAction[] {
    return chips.map(option => ({id: option.id, label: option.label, icon: option.icon}));
  }

  private findSources(): Record<number, AiSource[]> {
    const sources: Record<number, AiSource[]> = {};
    let answer = -1;
    let pending: AiSource[] = [];
    const place = () => {
      if (pending.length && answer >= 0) {
        sources[answer] = [...(sources[answer] ?? []), ...pending];
        pending = [];
      }
    };
    this.messages.forEach((message, index) => {
      if (message.from === 'USER') {
        place();
        answer = -1;
        pending = [];
      } else if (message.from === 'AI' && !message.status) {
        answer = index;
        place();
      } else if (message.from === 'ACTION' && message.data.tool === CITE_SOURCES_TOOL && message.data.status !== 'FAILURE') {
        pending.push(...aiSourcesOf(message.data.arguments));
        place();
      } else if (message.from === 'ACTION' && message.data.tool === HAND_OVER_TOOL && answer < 0 && pending.length
        && aiHandOverOf(message.data.arguments)) {
        answer = index;
        place();
      }
    });
    return sources;
  }

  private findQuotes(): Record<number, {name: string; icon: string; from: number; to: number; message: string}> {
    const quotes: Record<number, {name: string; icon: string; from: number; to: number; message: string}> = {};
    this.messages.forEach((message, index) => {
      if (message.from === 'USER') {
        const found = aiQuoteOf(message.content);
        if (found) {
          quotes[index] = {name: found.quote.name, icon: fileLanguage(found.quote.name).icon, from: found.quote.from, to: found.quote.to, message: found.message};
        }
      }
    });
    return quotes;
  }

  private findFiles(): Record<number, AiFile> {
    const files: Record<number, AiFile> = {};
    this.messages.forEach((message, index) => {
      if (message.from === 'ACTION' && message.data.tool === WRITE_FILE_TOOL) {
        const file = aiFileOf(message.data.executionId, message.data.arguments, !!message.data.edited);
        if (file) {
          files[index] = file;
        }
      }
    });
    return files;
  }

  private placeFiles(): Set<string> {
    const placed = new Set<string>();
    const names = [...this.latestFiles.keys()];
    const mentions = (step: AiHandOverStep, name: string) => [step.title, step.detail, step.markdown].some(part => part?.includes(name));
    Object.values(this.handOvers).forEach(card => {
      const groups = [card.handOver.steps, ...(card.handOver.choice?.options.map(option => option.steps ?? []) ?? [])];
      groups.forEach(steps => {
        steps.filter(step => step.file && !this.latestFiles.has(step.file)).forEach(step => step.file = undefined);
        names.filter(name => !steps.some(step => step.file === name)).forEach(name => {
          const last = [...steps].reverse().find(step => !step.file && mentions(step, name));
          if (last) {
            last.file = name;
          }
        });
        steps.filter(step => step.file).forEach(step => placed.add(step.file));
      });
    });
    return placed;
  }

  private findMadeFiles(): Record<number, AiMadeFile> {
    const files: Record<number, AiMadeFile> = {};
    this.messages.forEach((message, index) => {
      if (message.from === 'ACTION' && FILE_MAKING_TOOLS.has(message.data.tool) && message.data.status === 'SUCCESS') {
        const file = aiMadeFileOf(message.data.executionId, message.data.result);
        if (file) {
          files[index] = file;
        }
      }
    });
    return files;
  }

  private findHandOvers(): Record<number, {handOver: AiHandOver; wait: AiHandOverWait | null}> {
    const cards: Record<number, {handOver: AiHandOver; wait: AiHandOverWait | null}> = {};
    const waits = new Set<number>();
    let current = -1;
    let early = -1;
    const moved = new Set<number>();
    const after: Record<number, number> = {};
    const waitOf = (message: ActionChatMessage, index: number, before?: AiHandOverWait | null): AiHandOverWait => {
      let check = message.data.status === 'RUNNING' ? null : aiConnectionCheckOf(message.data.result);
      const tested = !!check?.test && !check.dataArriving;
      const startedAt = before?.check?.test && !before.check.dataArriving ? before.startedAt : message.data.startedAt;
      const key = message.data.executionId;
      const end = tested ? this.watchEnds[key] ?? aiHandOverWatchEnd(key) : undefined;
      const args = message.data.arguments as {deviceId?: unknown; waitSeconds?: unknown};
      const watch = tested && !end && typeof args?.deviceId === 'string'
        ? {key, deviceId: args.deviceId, since: check.since ?? startedAt, until: startedAt + Number(args.waitSeconds) * 1000} : undefined;
      const running = message.data.status === 'RUNNING' && this.loading || !!watch;
      if (running || tested) {
        waits.add(index);
      }
      let endedAt = message.data.durationMs != null ? message.data.startedAt + message.data.durationMs : undefined;
      if (end) {
        endedAt = end.at;
        if (end.kind === 'arrived' && check) {
          const readings = end.readings ?? [];
          check = {...check, dataArriving: true, failedStep: undefined, readings: readings.slice(0, 6), keyCount: readings.length, arrivedAt: end.at};
        }
      }
      return {running, startedAt, progress: message.data.progress, endedAt,
        check: message.data.status === 'RUNNING' && this.loading ? null : check, test: check?.test ?? before?.test, watch};
    };
    this.messages.forEach((message, index) => {
      if (message.from === 'USER') {
        if (current >= 0 && (!cards[current].handOver.waitFor || cards[current].wait?.check?.dataArriving)) {
          current = -1;
        }
        early = -1;
        return;
      }
      if (message.from !== 'ACTION') {
        return;
      }
      if (message.data.tool === HAND_OVER_TOOL) {
        const handOver = aiHandOverOf(message.data.arguments);
        if (handOver) {
          cards[index] = {handOver, wait: null};
          current = index;
          if (early >= 0 && handOver.waitFor) {
            cards[index].wait = waitOf(this.messages[early] as ActionChatMessage, early);
            moved.add(early);
            after[index] = early;
            early = -1;
          }
        }
      } else if (message.data.tool === CHECK_CONNECTION_TOOL
        && Number((message.data.arguments as {waitSeconds?: unknown})?.waitSeconds) > 0) {
        if (current >= 0 && cards[current].handOver.waitFor) {
          cards[current].wait = waitOf(message, index, cards[current].wait);
        } else if (current < 0) {
          early = index;
        }
      }
    });
    this.waitsInCards = waits;
    this.movedWaits = moved;
    this.waitAfterCard = after;
    return cards;
  }

  private findPlans(): Record<number, {steps: AiPlanStep[]; progress: AiPlanProgress | null; gate: boolean; replacedAfter: number | null}> {
    const plans: Record<number, {steps: AiPlanStep[]; progress: AiPlanProgress | null; gate: boolean; replacedAfter: number | null}> = {};
    let current = -1;
    this.messages.forEach((message, index) => {
      if (message.from !== 'ACTION') {
        return;
      }
      if (message.data.tool === PROPOSE_PLAN_TOOL) {
        const steps = aiPlanOf(message.data.arguments);
        if (steps.length) {
          if (current >= 0 && plans[current].progress && !this.planFinished(plans[current])) {
            plans[current].replacedAfter = plans[current].progress.done.length;
          }
          plans[index] = {steps, progress: null, gate: false, replacedAfter: null};
          current = index;
        }
      } else if (message.data.tool === UPDATE_PLAN_TOOL && current >= 0) {
        plans[current].progress = aiPlanProgressOf(message.data.arguments);
      }
    });
    if (current >= 0 && !this.loading && !plans[current].progress
      && !this.messages.slice(current + 1).some(message => message.from === 'USER')) {
      plans[current].gate = true;
    }
    return plans;
  }

  private planFinished(plan: {steps: AiPlanStep[]; progress: AiPlanProgress | null}): boolean {
    return aiPlanStatus(plan.steps, plan.progress).finished;
  }

  private findAnswers(): Record<number, AiQuestionAnswer[]> {
    const answers: Record<number, AiQuestionAnswer[]> = {};
    let questions: AiQuestion[] = [];
    this.messages.forEach((message, index) => {
      if (message.from === 'ACTION' && message.data.tool === ASK_USER_TOOL) {
        questions = aiQuestionsOf(message.data.arguments, this.severityWord);
      } else if (message.from === 'USER') {
        const found = questions.length ? aiAnswersOf(message.content, questions) : null;
        if (found) {
          answers[index] = found;
        }
        questions = [];
      }
    });
    return answers;
  }

  private findPrompts(): {index: number; items: AiPrompt[]} | null {
    if (this.loading) {
      return null;
    }
    let items: AiPrompt[] = [];
    let answer = -1;
    for (let i = this.messages.length - 1; i >= 0; i--) {
      const message = this.messages[i];
      if (message.from === 'USER') {
        break;
      }
      if (message.from === 'ACTION' && message.data.tool === SUGGEST_PROMPTS_TOOL && !items.length) {
        items = aiPromptsOf(message.data.arguments);
      }
      if (message.from === 'AI' && !message.status && answer < 0) {
        answer = i;
      }
    }
    const shown = this.ghostFirst ? items.slice(1) : items;
    return shown.length && answer >= 0 ? {index: answer, items: shown} : null;
  }

  private findLastAnswerIndex(): number {
    for (let i = this.messages.length - 1; i >= 0; i--) {
      const message = this.messages[i];
      if (message.from === 'AI' && !message.status) {
        return i;
      }
    }
    return -1;
  }

  dockClicked(event: MouseEvent): void {
    if (!(event.target as HTMLElement).closest('a, button')) {
      this.toDockCard();
    }
  }

  toDockCard(): void {
    const card = this.dock ? this.elementRef.nativeElement.querySelector<HTMLElement>(`[data-dock="${this.dock.index}"]`) : null;
    if (!card) {
      return;
    }
    const scroller = this.scroller;
    const top = scroller.scrollTop + card.getBoundingClientRect().top - scroller.getBoundingClientRect().top - 12;
    scroller.scrollTo({top: Math.max(0, top), behavior: this.motion('smooth')});
  }

  watchEnded(end: AiHandOverWatchEnd): void {
    aiSaveHandOverWatchEnd(end);
    this.watchEnds = {...this.watchEnds, [end.key]: end};
    this.handOvers = this.findHandOvers();
    this.dock = this.findDock();
    if (end.kind === 'arrived') {
      this.deviceArrived.emit();
    }
  }

  testSent(executionId: string): void {
    this.sentTests = {...this.sentTests, [executionId]: true};
    this.dock = this.findDock();
  }

  dockTest(): void {
    const id = this.dock ? (this.messages[this.dock.index] as ActionChatMessage)?.data.executionId : null;
    if (id) {
      this.testRequests = {...this.testRequests, [id]: (this.testRequests[id] ?? 0) + 1};
    }
  }

  private findDock(): AiDockRow | null {
    const lastUser = this.messages.map(message => message.from).lastIndexOf('USER');
    const handIndex = Object.keys(this.handOvers).map(Number).pop();
    const card = handIndex !== undefined ? this.handOvers[handIndex] : undefined;
    if (card?.handOver.waitFor && card.wait && !card.wait.check?.dataArriving && (card.wait.running || handIndex > lastUser)) {
      return {kind: 'hand', index: handIndex, text: card.handOver.title, state: card.wait.running ? 'listen' : 'stopped',
        canTest: !!card.handOver.test?.sample && card.handOver.waitFor === 'message' && !card.wait.test
          && !this.sentTests[(this.messages[handIndex] as ActionChatMessage)?.data.executionId]};
    }
    const planIndex = Object.keys(this.plans).map(Number).pop();
    const plan = planIndex !== undefined ? this.plans[planIndex] : undefined;
    if (!plan?.progress || plan.replacedAfter !== null || this.planFinished(plan)) {
      return null;
    }
    const status = aiPlanStatus(plan.steps, plan.progress);
    const step = plan.steps[Math.max(0, status.now - 1)];
    return {kind: 'plan', index: planIndex, text: step?.text.replace(/`/g, '') ?? '', state: this.loading ? 'run' : 'idle',
      count: this.translate.instant('ai-assistant.plan.done-of', {done: status.done, count: status.counted})};
  }

  private followDock(): void {
    const scroller = this.scroller;
    if (scroller !== this.dockScroller) {
      this.dockScroller?.removeEventListener('scroll', this.placeDockOnScroll);
      scroller.addEventListener('scroll', this.placeDockOnScroll, {passive: true});
      this.dockScroller = scroller;
    }
    this.watchIntent(scroller);
    setTimeout(() => this.placeDock());
  }

  private watchIntent(scroller: HTMLElement): void {
    if (scroller === this.intentScroller) {
      return;
    }
    this.unwatchIntent();
    INTENT_EVENTS.forEach(type => scroller.addEventListener(type, this.markUserInput, {passive: true}));
    scroller.addEventListener('scroll', this.trackIntent, {passive: true});
    this.intentScroller = scroller;
  }

  private unwatchIntent(): void {
    const scroller = this.intentScroller;
    if (!scroller) {
      return;
    }
    INTENT_EVENTS.forEach(type => scroller.removeEventListener(type, this.markUserInput));
    scroller.removeEventListener('scroll', this.trackIntent);
    this.intentScroller = undefined;
  }

  private shouldFollow(): boolean {
    return this.following || this.isNearBottom();
  }

  private placeDock(): void {
    let visible = false;
    let below = this.dockBelow;
    if (this.dock && !this.slotTaken) {
      const card = this.elementRef.nativeElement.querySelector<HTMLElement>(`[data-dock="${this.dock.index}"]`);
      if (card) {
        const box = this.scroller.getBoundingClientRect();
        const rect = card.getBoundingClientRect();
        visible = Math.min(rect.bottom, box.bottom) - Math.max(rect.top, box.top) <= 40;
        below = rect.top >= box.bottom - 40;
      }
    }
    if (below !== this.dockBelow) {
      this.dockBelow = below;
      this.cd.markForCheck();
    }
    if (visible !== this.dockVisible) {
      this.dockVisible = visible;
      this.dockShown.emit(visible);
      this.cd.markForCheck();
    }
  }

  ngOnDestroy(): void {
    this.dockScroller?.removeEventListener('scroll', this.placeDockOnScroll);
    this.unwatchIntent();
    clearTimeout(this.copiedTimeout);
    clearTimeout(this.dayTimer);
    this.releaseBottom?.();
    this.releaseAsk?.();
  }

  private pinToBottom(place?: () => void, duration = AiChatMessagesComponent.PIN_TO_BOTTOM_MS): void {
    this.releaseBottom?.();
    const scroller = this.scroller;
    const stick = place ?? (() => scroller.scrollTop = scroller.scrollHeight);
    const observer = new ResizeObserver(stick);
    observer.observe(this.elementRef.nativeElement);
    const release = () => {
      observer.disconnect();
      clearTimeout(timeout);
      scroller.removeEventListener('wheel', release);
      scroller.removeEventListener('touchstart', release);
      scroller.removeEventListener('keydown', release);
      scroller.removeEventListener('pointerdown', release);
      this.releaseBottom = undefined;
    };
    const timeout = setTimeout(release, duration);
    scroller.addEventListener('wheel', release, {passive: true});
    scroller.addEventListener('touchstart', release, {passive: true});
    scroller.addEventListener('keydown', release);
    scroller.addEventListener('pointerdown', release, {passive: true});
    this.releaseBottom = release;
    stick();
  }

  private followTurnEnd(): void {
    const scroller = this.scroller;
    const answers = this.elementRef.nativeElement.querySelectorAll('.ai');
    const answer = answers[answers.length - 1] as HTMLElement | undefined;
    this.pinToBottom(() => {
      let target = scroller.scrollHeight - scroller.clientHeight;
      if (answer?.isConnected) {
        const top = answer.getBoundingClientRect().top - scroller.getBoundingClientRect().top + scroller.scrollTop - 8;
        target = Math.min(target, top);
      }
      if (target > scroller.scrollTop) {
        scroller.scrollTop = target;
      }
    }, AiChatMessagesComponent.TURN_END_FOLLOW_MS);
  }

  scrollToBottom(behavior: ScrollBehavior = 'smooth'): void {
    const el = this.scroller;
    el.scrollTo({top: el.scrollHeight, behavior: this.motion(behavior)});
  }

  private revealLastApproval(): void {
    const cards = this.elementRef.nativeElement.querySelectorAll('tb-ai-approval-card');
    const card = cards[cards.length - 1] as HTMLElement | undefined;
    if (!card) {
      return;
    }
    const scroller = this.scroller;
    this.pinToBottom(() => {
      scroller.scrollTop = scroller.scrollHeight;
      const top = card.getBoundingClientRect().top - scroller.getBoundingClientRect().top;
      if (top < 0) {
        scroller.scrollTop += top - 8;
      }
    });
  }

  scrollToLastUserMessage(): void {
    this.scrollToStart(this.elementRef.nativeElement.querySelectorAll('.user'));
  }

  private scrollToLastAiMessage(): void {
    this.scrollToStart(this.elementRef.nativeElement.querySelectorAll('.ai'));
  }

  private scrollToStart(messages: NodeListOf<HTMLElement>): void {
    const message = messages[messages.length - 1];
    const scroller = this.scroller;
    if (!message || !scroller) {
      return;
    }
    const top = scroller.scrollTop + message.getBoundingClientRect().top - scroller.getBoundingClientRect().top;
    scroller.scrollTo({top, behavior: this.motion('smooth')});
  }

  parseResult(msg: string): string {
    if (this.isValidJson(msg)) {
      const parsedMsg = JSON.parse(msg);
      if (Array.isArray(parsedMsg)) {
        const dashboardList = parsedMsg.map((item) => {
          return '\n' +
            '#### 📊️ ' + item.name + '\n' +
            '*Assigned to: **' + item.assignedTo + '***\n\n' +
            item.description + '\n';
        });
        return dashboardList.join('---\n');
      } else {
        return '```json\n' +
          msg +
          '{:copy-code}\n' +
          '```';
      }
    } else {
      return aiFenceMeta(msg);
    }
  }

  private motion(behavior: ScrollBehavior): ScrollBehavior {
    return behavior === 'smooth' && matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : behavior;
  }

  private following = true;
  private userInputAt = 0;
  private intentScroller: HTMLElement | undefined;
  private readonly markUserInput = () => this.userInputAt = performance.now();
  private readonly trackIntent = () => {
    if (this.isNearBottom()) {
      this.following = true;
    } else if (performance.now() - this.userInputAt < AiChatMessagesComponent.USER_SCROLL_MS) {
      this.following = false;
    }
  };

  private get scroller(): HTMLElement {
    return this.scrollContainer ?? this.elementRef.nativeElement;
  }

  private isNearBottom(threshold = 150): boolean {
    const el = this.scroller;
    return el.scrollHeight - el.scrollTop - el.clientHeight <= threshold;
  }

  private isValidJson(str: string): boolean {
    try {
      const result = JSON.parse(str);
      return (typeof result === 'object' && result !== null);
    } catch (e) {
      return false;
    }
  }
}
