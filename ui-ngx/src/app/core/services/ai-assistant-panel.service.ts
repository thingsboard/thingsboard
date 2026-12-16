// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { computed, DestroyRef, effect, inject, Injectable, OnDestroy, signal } from '@angular/core';
import { defer, Observable, Subject } from 'rxjs';
import { buffer, debounceTime, distinctUntilChanged, filter, finalize, map } from 'rxjs/operators';
import { NavigationCancel, NavigationEnd, NavigationError, NavigationSkipped, NavigationStart, Router } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { AiAssistantPanelConfig, AiAssistantViewType, AiChatClientContext, aiClientOs, AiChatView, AiPromptMessage } from '@shared/models/ai-chat.models';
import { EntityId } from '@shared/models/id/entity-id';
import { getDefaultTimezone } from '@shared/models/time/time.models';
import { LocalStorageService } from '@core/local-storage/local-storage.service';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { selectAuthUser } from '@core/auth/auth.selectors';

export interface AiCustomizationSaved {
  kind: 'MAIL_TEMPLATES' | 'TRANSLATION' | 'MENU' | 'MOBILE_QR_CODE' | 'TWO_FACTOR' | 'PROFILE' | 'ACCOUNT_SECURITY' | 'ACCOUNT_NOTIFICATIONS' | 'MAIL_SERVER';
  locale?: string;
  menuId?: string;
  deleted?: boolean;
}

export interface AiComposedPrompt {
  text: string;
  send: boolean;
}

@Injectable({ providedIn: 'root' })
export class AiAssistantPanelService implements OnDestroy {

  private _editorDraftProvider: (() => unknown | null) | null = null;

  private static readonly WITHOUT_PANEL = ['/home', '/ai-assistant'];

  private static readonly OPEN_KEY = 'tb-ai-panel-open';
  private static readonly RELOAD_DEBOUNCE_MS = 1000;
  private static readonly CHATS_KEY = 'tb-ai-panel-chats';

  private _open = signal(AiAssistantPanelService.readSession(AiAssistantPanelService.OPEN_KEY) === 'true');
  readonly open = this._open.asReadonly();

  private openSync = effect(() => AiAssistantPanelService.writeSession(AiAssistantPanelService.OPEN_KEY, this._open() ? 'true' : null));

  private _restored = signal(this._open());
  readonly restored = this._restored.asReadonly();

  private _suppressed = signal(false);
  readonly suppressed = this._suppressed.asReadonly();

  private _enabled = signal(false);
  readonly enabled = this._enabled.asReadonly();

  private _config = signal<AiAssistantPanelConfig | null>(null);
  readonly config = this._config.asReadonly();

  private _detailsOpen = signal(false);
  readonly detailsOpen = this._detailsOpen.asReadonly();

  private _clientContext = signal<AiChatClientContext | null>(null);
  readonly clientContext = this._clientContext.asReadonly();

  private _sentClientContextByChat = new Map<string, AiChatClientContext>();


  private _lastChatIdByContext = signal<ReadonlyMap<string, string>>(AiAssistantPanelService.readChats());

  private static readonly AUTO_APPROVE_STORAGE_KEY = 'aiAssistantAutoApproveChats';

  private localStorage = inject(LocalStorageService);
  private store = inject(Store<AppState>);
  private destroyRef = inject(DestroyRef);
  private router = inject(Router);

  private _openByEntry = new Map<number, boolean>();
  private _entryId = 0;
  private _restoreOpen: boolean | null = null;

  private routeWatch = (() => {
    this.syncSuppressed(this.router.url);
    this.router.events.pipe(
      filter(event => event instanceof NavigationCancel || event instanceof NavigationError || event instanceof NavigationSkipped),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(() => {
      this._restoreOpen = null;
      this.syncSuppressed(this.router.url);
    });
    this.router.events.pipe(
      filter((event): event is NavigationStart => event instanceof NavigationStart),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(event => {
      this._openByEntry.set(this._entryId, this._open());
      const restoredId = event.navigationTrigger === 'popstate' ? event.restoredState?.navigationId : undefined;
      this._restoreOpen = restoredId !== undefined && this._openByEntry.has(restoredId) ? this._openByEntry.get(restoredId) : null;
      this._entryId = event.id;
      const suppressed = AiAssistantPanelService.withoutPanel(event.url);
      this._suppressed.set(suppressed);
      if (suppressed) {
        this._open.set(false);
      }
    });
    this.router.events.pipe(
      filter((event): event is NavigationEnd => event instanceof NavigationEnd),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(event => {
      const suppressed = this.syncSuppressed(event.urlAfterRedirects);
      if (suppressed && !AiAssistantPanelService.onAiPage(event.urlAfterRedirects)) {
        this._composed.set(null);
      }
      const openHere = this._openOnArrival && !suppressed;
      if (!suppressed) {
        this._openOnArrival = false;
      }
      if (openHere) {
        this._open.set(true);
      } else if (!suppressed && this._restoreOpen !== null) {
        this._open.set(this._restoreOpen);
      }
      this._restoreOpen = null;
    });
  })();

  private syncSuppressed(url: string): boolean {
    const suppressed = AiAssistantPanelService.withoutPanel(url);
    this._suppressed.set(suppressed);
    if (suppressed) {
      this._open.set(false);
    }
    return suppressed;
  }

  private static readSession(key: string): string | null {
    try {
      return sessionStorage.getItem(key);
    } catch {
      return null;
    }
  }

  private static writeSession(key: string, value: string | null): void {
    try {
      if (value === null) {
        sessionStorage.removeItem(key);
      } else {
        sessionStorage.setItem(key, value);
      }
    } catch {
      return;
    }
  }

  private static readChats(): Map<string, string> {
    try {
      const stored = JSON.parse(AiAssistantPanelService.readSession(AiAssistantPanelService.CHATS_KEY) ?? '{}');
      return new Map(Object.entries(stored).filter((entry): entry is [string, string] => typeof entry[1] === 'string'));
    } catch {
      return new Map();
    }
  }

  private storeChats(chats: ReadonlyMap<string, string>): void {
    this._lastChatIdByContext.set(chats);
    AiAssistantPanelService.writeSession(AiAssistantPanelService.CHATS_KEY,
      chats.size ? JSON.stringify(Object.fromEntries(chats)) : null);
  }

  private static onAiPage(url: string): boolean {
    const path = (url || '/').split(/[?#]/)[0];
    return path === '/ai-assistant' || path.startsWith('/ai-assistant/');
  }

  private static withoutPanel(url: string): boolean {
    const path = (url || '/').split(/[?#]/)[0];
    return path === '/' || AiAssistantPanelService.WITHOUT_PANEL.some(page => path === page || path.startsWith(page + '/'));
  }

  private _autoApproveUserId: string | null = null;

  private _autoApproveUserSync = this.store.select(selectAuthUser).pipe(
    map(user => user?.userId ?? null),
    distinctUntilChanged(),
    takeUntilDestroyed(this.destroyRef)
  ).subscribe(userId => {
    if (this._autoApproveUserId !== null && userId !== this._autoApproveUserId) {
      this.resetUserState();
    }
    this._autoApproveUserId = userId;
  });

  private resetUserState(): void {
    this._open.set(false);
    this._sentClientContextByChat.clear();
    this._carried = null;
    this._handOff = null;
    this.storeChats(new Map());
  }

  private _updatedData$ = new Subject<Array<EntityId>>();
  readonly updatedData$ = this._updatedData$.asObservable();
  readonly updatedDataBatches$: Observable<Array<EntityId>> = this.updatedData$.pipe(
    buffer(this.updatedData$.pipe(debounceTime(AiAssistantPanelService.RELOAD_DEBOUNCE_MS))),
    map(batches => batches.flat())
  );

  private _teardownTimer: NodeJS.Timeout;

  private static readonly CARRY_MS = 15000;
  private _carried: {chatId: string; from: string | null; at: number} | null = null;

  private static readonly FROM_AI_PAGE = 'ai-assistant-page';

  private _openOnArrival = false;

  private _handOff: AiPromptMessage | null = null;

  handOff(prompt: AiPromptMessage): void {
    this._handOff = prompt;
  }

  takeHandOff(): AiPromptMessage | null {
    const prompt = this._handOff;
    this._handOff = null;
    return prompt;
  }

  carryChat(chatId: string): void {
    this._carried = {chatId, from: this.contextKey(), at: Date.now()};
  }

  carryChatToPage(chatId: string): void {
    this._carried = {chatId, from: AiAssistantPanelService.FROM_AI_PAGE, at: Date.now()};
    this._openOnArrival = true;
  }

  hasCarriedChat(): boolean {
    return !!this._carried;
  }

  takeCarriedChat(): string | undefined {
    const carried = this._carried;
    const key = this.contextKey();
    const fromPage = carried?.from === AiAssistantPanelService.FROM_AI_PAGE;
    if (!carried || (key === null && !fromPage) || key === carried.from) {
      return undefined;
    }
    this._carried = null;
    if (Date.now() - carried.at > AiAssistantPanelService.CARRY_MS) {
      return undefined;
    }
    if (key !== null) {
      this.storeChats(new Map(this._lastChatIdByContext()).set(key, carried.chatId));
    }
    return carried.chatId;
  }

  toggle(): void {
    if (this._suppressed() && !this._open()) {
      return;
    }
    this._restored.set(false);
    this._open.update(open => !open);
  }

  forgetChat(chatId: string): void {
    this._sentClientContextByChat.delete(chatId);
    this.storeChats(new Map([...this._lastChatIdByContext()].filter(([, id]) => id !== chatId)));
  }

  takeStoredAutoApproveChats(): string[] {
    const key = `${AiAssistantPanelService.AUTO_APPROVE_STORAGE_KEY}_${this._autoApproveUserId ?? 'anonymous'}`;
    try {
      const ids = this.localStorage.getItem(key);
      if (ids !== null) {
        this.localStorage.removeItem(key);
      }
      return Array.isArray(ids) ? ids as string[] : [];
    } catch {
      return [];
    }
  }

  // Identifies the assistant "session" a chat belongs to. List and entity-detail views of the
  // same domain collapse to a single key (they are one master-detail page), so focusing an entity
  // does not switch the chat. Dashboards are keyed per id, since each is a separate full-page context.
  readonly contextKey = computed<string | null>(() => {
    const view = this._clientContext()?.view;
    if (!view) {
      return null;
    }
    switch (view.type) {
      case AiAssistantViewType.DASHBOARD:
        return view.entityId ? `DASHBOARD:${view.entityId.id}` : 'DASHBOARD';
      case AiAssistantViewType.ALARM_RULE:
      case AiAssistantViewType.ALARM_RULE_LIST:
      case AiAssistantViewType.ALARM_LIST:
      case AiAssistantViewType.ALARM:
        return 'ALARM_RULE';
      case AiAssistantViewType.CALCULATED_FIELD:
      case AiAssistantViewType.CALCULATED_FIELD_LIST:
        return 'CALCULATED_FIELD';
      case AiAssistantViewType.DEVICE:
      case AiAssistantViewType.DEVICE_LIST:
        return 'DEVICE';
      case AiAssistantViewType.DEVICE_GROUP:
      case AiAssistantViewType.DEVICE_GROUP_LIST:
        return 'DEVICE_GROUP';
      case AiAssistantViewType.ASSET:
      case AiAssistantViewType.ASSET_LIST:
        return 'ASSET';
      case AiAssistantViewType.ASSET_GROUP:
      case AiAssistantViewType.ASSET_GROUP_LIST:
        return 'ASSET_GROUP';
      case AiAssistantViewType.ENTITY_VIEW:
      case AiAssistantViewType.ENTITY_VIEW_LIST:
        return 'ENTITY_VIEW';
      case AiAssistantViewType.ENTITY_VIEW_GROUP:
      case AiAssistantViewType.ENTITY_VIEW_GROUP_LIST:
        return 'ENTITY_VIEW_GROUP';
      case AiAssistantViewType.DASHBOARD_GROUP:
      case AiAssistantViewType.DASHBOARD_GROUP_LIST:
        return 'DASHBOARD_GROUP';
      case AiAssistantViewType.DEVICE_PROFILE:
      case AiAssistantViewType.DEVICE_PROFILE_LIST:
        return 'DEVICE_PROFILE';
      case AiAssistantViewType.ASSET_PROFILE:
      case AiAssistantViewType.ASSET_PROFILE_LIST:
        return 'ASSET_PROFILE';
      case AiAssistantViewType.CUSTOMER:
      case AiAssistantViewType.CUSTOMER_LIST:
        return 'CUSTOMER';
      case AiAssistantViewType.USER:
      case AiAssistantViewType.USER_LIST:
        return 'USER';
      case AiAssistantViewType.RULE_CHAIN:
      case AiAssistantViewType.RULE_CHAIN_LIST:
        return 'RULE_CHAIN';
      case AiAssistantViewType.INTEGRATION:
      case AiAssistantViewType.INTEGRATION_LIST:
        return 'INTEGRATION';
      case AiAssistantViewType.CONVERTER:
      case AiAssistantViewType.CONVERTER_LIST:
        return 'CONVERTER';
      case AiAssistantViewType.NOTIFICATION_INBOX:
      case AiAssistantViewType.SENT_NOTIFICATION_LIST:
      case AiAssistantViewType.NOTIFICATION_TEMPLATE_LIST:
      case AiAssistantViewType.NOTIFICATION_RECIPIENT_LIST:
      case AiAssistantViewType.NOTIFICATION_RULE_LIST:
      case AiAssistantViewType.NOTIFICATION_TEMPLATE:
      case AiAssistantViewType.NOTIFICATION_RULE:
      case AiAssistantViewType.NOTIFICATION_RECIPIENT:
        return 'NOTIFICATION';
      default:
        return view.type;
    }
  });

  private static readonly STARTED_KEY = 'tb-ai-panel-started';
  private static readonly STARTED_MAX = 20;

  private _startedByContext = signal<Record<string, string[]>>(AiAssistantPanelService.readStarted());

  private static readStarted(): Record<string, string[]> {
    try {
      const stored = JSON.parse(AiAssistantPanelService.readSession(AiAssistantPanelService.STARTED_KEY) ?? '{}');
      return stored && typeof stored === 'object' ? stored : {};
    } catch {
      return {};
    }
  }

  noteStartedHere(chatId: string): void {
    const key = this.contextKey();
    if (!key) {
      return;
    }
    this._startedByContext.update(started => {
      const next = {...started, [key]: [chatId, ...(started[key] ?? []).filter(id => id !== chatId)].slice(0, AiAssistantPanelService.STARTED_MAX)};
      AiAssistantPanelService.writeSession(AiAssistantPanelService.STARTED_KEY, JSON.stringify(next));
      return next;
    });
  }

  chatsStartedHere(): string[] {
    const key = this.contextKey();
    return key ? this._startedByContext()[key] ?? [] : [];
  }

  setLastChatId(id: string | undefined): void {
    const key = this.contextKey();
    if (!key) {
      return;
    }
    const chats = new Map(this._lastChatIdByContext());
    if (id) {
      chats.set(key, id);
    } else {
      chats.delete(key);
    }
    this.storeChats(chats);
  }

  readonly pageChatId = computed<string | undefined>(() => {
    const key = this.contextKey();
    return key ? this._lastChatIdByContext().get(key) : undefined;
  });

  lastChatIdForContext(): string | undefined {
    return this.pageChatId();
  }

  close(): void {
    this._restored.set(false);
    this._open.set(false);
  }

  openPanel(): void {
    if (this._suppressed()) {
      return;
    }
    this._restored.set(false);
    this._open.set(true);
  }

  private _composed = signal<AiComposedPrompt | null>(null);
  readonly composed = this._composed.asReadonly();

  compose(text: string, send = false): void {
    this._composed.set({text, send});
    if (!this._suppressed()) {
      this.openPanel();
    } else if (!AiAssistantPanelService.onAiPage(this.router.url)) {
      this.router.navigateByUrl('/ai-assistant');
    }
  }

  ask(text: string): void {
    this.compose(text, true);
  }

  takeComposed(): AiComposedPrompt | null {
    const composed = this._composed();
    this._composed.set(null);
    return composed;
  }

  setEnabled(enabled: boolean): void {
    this._enabled.set(enabled);
    if (enabled) {
      clearTimeout(this._teardownTimer);
    }
  }

  private _viewName = signal<string | null>(null);
  readonly viewName = this._viewName.asReadonly();

  setViewName(name: string | null): void {
    if (this._focus) {
      this._focus.previousName = name?.trim() || null;
      return;
    }
    this._viewName.set(name?.trim() || null);
  }

  setConfig(config: AiAssistantPanelConfig | null): void {
    this._config.set(config);
  }

  setDetailsOpen(open: boolean): void {
    this._detailsOpen.set(open);
  }

  private _focus: {context: AiChatClientContext; previous: AiChatClientContext; previousName: string | null} | null = null;

  setClientContext(ctx: AiChatClientContext | null): void {
    if (this._focus && ctx) {
      this._focus.previous = ctx;
      return;
    }
    this._focus = null;
    this._clientContext.set(ctx);
  }

  setClientContextForView(view: AiChatView): void {
    this.setClientContext({view, timeZone: getDefaultTimezone(), os: aiClientOs()});
  }

  focusWhile<T>(view: AiChatView, name: string | null | undefined, until: Observable<T>): Observable<T> {
    return defer(() => {
      const previous = this._clientContext();
      if (!previous || !view.entityId?.id) {
        return until;
      }
      const focus = {context: {view, timeZone: getDefaultTimezone(), os: aiClientOs()}, previous, previousName: this._viewName()};
      this._focus = focus;
      this._clientContext.set(focus.context);
      this._viewName.set(name?.trim() || null);
      return until.pipe(finalize(() => {
        if (this._focus === focus) {
          this._focus = null;
          this._clientContext.set(focus.previous);
          this._viewName.set(focus.previousName);
        }
      }));
    });
  }

  getSentClientContext(chatId: string): AiChatClientContext | undefined {
    return this._sentClientContextByChat.get(chatId);
  }

  markClientContextSent(chatId: string, ctx: AiChatClientContext): void {
    this._sentClientContextByChat.set(chatId, ctx);
  }

  ngOnDestroy(): void {
    this._updatedData$.complete();
  }

  private _whiteLabelingSaved$ = new Subject<'GENERAL' | 'LOGIN'>();
  readonly whiteLabelingSaved$ = this._whiteLabelingSaved$.asObservable();

  emitWhiteLabelingSaved(target: 'GENERAL' | 'LOGIN'): void {
    this._whiteLabelingSaved$.next(target);
  }

  private _customizationSaved$ = new Subject<AiCustomizationSaved>();
  readonly customizationSaved$ = this._customizationSaved$.asObservable();

  customizationReload$(kind: AiCustomizationSaved['kind'], clean: () => boolean = () => true): Observable<AiCustomizationSaved> {
    return this.customizationSaved$.pipe(filter(event => event.kind === kind && clean()));
  }

  emitCustomizationSaved(event: AiCustomizationSaved): void {
    this._customizationSaved$.next(event);
  }

  setEditorDraftProvider(provider: (() => unknown | null) | null): void {
    this._editorDraftProvider = provider;
  }

  editorDraft(): unknown | null {
    try {
      return this._editorDraftProvider ? this._editorDraftProvider() : null;
    } catch (e) {
      return null;
    }
  }

  private readonly _keptEdits = signal<{kind: 'dashboard' | 'entity'; reload: () => void} | null>(null);
  readonly keptEdits = this._keptEdits.asReadonly();

  keepEdits(kind: 'dashboard' | 'entity', reload: () => void): void {
    this._keptEdits.set({kind, reload});
  }

  clearKeptEdits(kind?: 'dashboard' | 'entity'): void {
    if (!kind || this._keptEdits()?.kind === kind) {
      this._keptEdits.set(null);
    }
  }

  reloadKeptEdits(): void {
    const kept = this._keptEdits();
    this._keptEdits.set(null);
    kept?.reload();
  }

  emitUpdatedData(affectedEntities: Array<EntityId>): void {
    this._updatedData$.next(affectedEntities);
  }

  teardown(): void {
    this._keptEdits.set(null);
    this._editorDraftProvider = null;
    this._enabled.set(false);
    this._detailsOpen.set(false);
    this._focus = null;
    this._clientContext.set(null);
    this._viewName.set(null);
    this._sentClientContextByChat.clear();
    this._teardownTimer = setTimeout(() => {
      this._config.set(null);
    });
  }
}
