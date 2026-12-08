// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { aiFileName } from '@home/components/ai/ai-file.models';
import {
  AfterViewInit,
  ChangeDetectionStrategy,
  Component,
  computed,
  ElementRef,
  EventEmitter,
  inject,
  Input,
  OnChanges,
  OnDestroy,
  Output,
  Renderer2,
  SecurityContext,
  signal,
  SimpleChanges,
  untracked,
  ViewChild
} from '@angular/core';
import { FormControl } from '@angular/forms';
import { toSignal } from '@angular/core/rxjs-interop';
import { Subscription } from 'rxjs';
import { take } from 'rxjs/operators';
import { TranslateService } from '@ngx-translate/core';
import { MatDialog } from '@angular/material/dialog';
import { AiShortcutsDialogComponent } from '@home/components/ai/ai-shortcuts-dialog.component';
import { DomSanitizer } from '@angular/platform-browser';
import { guid } from '@core/utils';
import { AiSlashService } from '@core/services/ai-slash.service';
import { AI_DICTATION_MOD, AiDictationService } from '@core/services/ai-dictation.service';
import { aiMicConstraints, AiDictationFailure, AiDictationMeter, AiDictationRun } from '@core/services/ai-dictation-run';
import { MatMenuTrigger } from '@angular/material/menu';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { ActionNotificationShow } from '@core/notification/notification.actions';
import { aiToast } from '@home/components/ai/ai-toast.models';
import { AiResourceService } from '@core/http/ai-resource.service';
import { AI_IMAGE_MEDIA_TYPES, AiLinesQuote, AiPromptMessage, AiResourceConfig, AiResourceInfo } from '@shared/models/ai-chat.models';
import {
  AI_SVG_EXTENSION,
  aiAttachmentKind,
  fitAiImage,
  formatAiFileSize,
  isAiAttachmentAccepted,
  isAiSvg,
  namePastedImage,
  svgToAiImage,
  aiServerMessage, aiResourceFact } from '@home/components/ai/ai-attachment.models';

interface PendingAttachment {
  key: string;
  name: string;
  size: number;
  icon: string;
  kind: string;
  status: 'uploading' | 'ready' | 'error';
  progress: number;
  reason?: string;
  previewUrl?: string;
  resource?: AiResourceInfo;
  upload?: Subscription;
}

const FLY_DURATION = 520;
const QUIET_MS = 10000;
const HOLD_MS = 400;
const HOLD_LIVE_MS = 2500;
const HIDDEN_STOP_MS = 1000;
const ESC_GAP = 500;
const SAID_MS = 450;
const EQ_STEP_MS = 80;
const MIC_KEY = 'tb-ai-microphone';

const follower = () => {
  let value = 0;
  let at = 0;
  return (x: number): number => {
    const now = performance.now();
    const k = 1 - Math.pow(1 - (x > value ? 0.5 : 0.12), Math.min(6, at ? (now - at) / 16.7 : 1));
    at = now;
    value += (x - value) * k;
    return value;
  };
};

export type AiMicState = 'idle' | 'wait' | 'on' | 'quiet' | 'blocked';

interface DictationBase {
  before: string;
  after: string;
  orig: string;
}

const MIC_WHY: Partial<Record<AiDictationFailure, string>> = {
  'not-allowed': 'ai-assistant.dictation.why-not-allowed',
  'audio-capture': 'ai-assistant.dictation.why-no-microphone',
  'busy': 'ai-assistant.dictation.why-busy',
  'network': 'ai-assistant.dictation.why-network',
  'no-credits': 'ai-assistant.dictation.why-no-credits'
};

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tb-ai-prompt-input',
  templateUrl: './ai-prompt-input.component.html',
  styleUrls: ['./ai-prompt-input.component.scss'],
  standalone: false
})
export class AiPromptInputComponent implements OnChanges, AfterViewInit, OnDestroy {

  readonly fileName = aiFileName;

  private aiResourceService = inject(AiResourceService);
  private translate = inject(TranslateService);
  private sanitizer = inject(DomSanitizer);
  private renderer = inject(Renderer2);
  private dialog = inject(MatDialog);
  private host = inject<ElementRef<HTMLElement>>(ElementRef);
  private dictation = inject(AiDictationService);
  private store = inject<Store<AppState>>(Store);

  readonly micKey = [AI_DICTATION_MOD, 'Shift', 'Space'];
  readonly meterDots = Array.from({length: 24});
  readonly micEnabled = this.dictation.enabled;
  micState = signal<AiMicState>('idle');
  micHeld = signal(false);
  micWhy = signal('');
  micDevices = signal<Array<{deviceId: string; label: string}>>([]);
  micNamed = signal(true);
  micDeviceName = signal('');
  micLive = signal('');
  listening = computed(() => this.micState() === 'on' || this.micState() === 'wait');

  @ViewChild('micMenuTrigger') micMenuTrigger: MatMenuTrigger;
  micMenuOpen = signal(false);
  @ViewChild('mic') micButton: ElementRef<HTMLButtonElement>;

  private run: AiDictationRun | null = null;
  private base: DictationBase | null = null;
  private placed = '';
  private caret = 0;
  private committing = false;
  private quietTimer: ReturnType<typeof setTimeout> | undefined;
  private heldTimer: ReturnType<typeof setTimeout> | undefined;
  private pressAt = 0;
  private pressed = false;
  private clickFromPress = false;
  private pressTouch = false;
  private escAt = 0;
  private deviceId: string | null = this.storedDevice();
  private frame = 0;
  private meterFrame = 0;
  private meterStream: MediaStream | null = null;
  private meterContext: AudioContext | null = null;
  private eqAt = 0;
  private saidRuns: Array<{a: number; b: number; t: number}> = [];
  private removeDictation: () => void;
  private readonly handle = {stop: () => this.stopDictation()};
  private hiddenTimer: ReturnType<typeof setTimeout> | undefined;
  private readonly onVisibility = () => {
    clearTimeout(this.hiddenTimer);
    if (document.hidden && this.listening()) {
      this.hiddenTimer = setTimeout(() => {
        if (document.hidden && this.listening()) {
          this.stopDictation();
        }
      }, HIDDEN_STOP_MS);
    }
  };
  private readonly onSelection = () => this.caretMoved();

  @Input() placeholder = '';

  @Input() suggestion: string | null = null;

  ghostTight = signal(false);

  @Input() quote: AiLinesQuote | null = null;

  @Output() quoteRemoved = new EventEmitter<void>();

  @Input() loading: boolean;

  @Input() docked = false;

  @Input() slim = false;

  @Input() pinned = false;

  @Input() dropZone: HTMLElement;

  @Input() showAutoApprove = false;

  @Input() autoApprove = false;

  @Input() autoApproveInChat = true;

  @Output() messageSent = new EventEmitter<AiPromptMessage>();

  @Output() autoApproveChange = new EventEmitter<boolean>();

  @Input() stoppable = false;

  @Input() stopping = false;

  @Input() sendWhileWorking = false;

  @Input() blocked = false;

  @Output() stopped = new EventEmitter<void>();

  get working(): boolean {
    return this.loading && this.stoppable;
  }

  get canStop(): boolean {
    return this.working && !(this.sendWhileWorking && this.hasContent());
  }

  stop(): void {
    if (this.working && !this.stopping) {
      this.stopped.emit();
    }
  }

  @ViewChild('textarea') textarea!: ElementRef<HTMLTextAreaElement>;

  private slash = inject(AiSlashService);
  private removeSlash: () => void;

  @ViewChild('fileInput') fileInput!: ElementRef<HTMLInputElement>;

  message = new FormControl<string>('');

  config = toSignal(this.aiResourceService.getConfig(), {initialValue: null as AiResourceConfig | null});

  attachments = signal<PendingAttachment[]>([]);

  attachEnabled = computed(() => !!this.config());

  accept = computed(() => this.config() ? [...this.config().extensions, AI_SVG_EXTENSION].join(',') : '');

  maxPerMessage = computed(() => this.config()?.maxPerMessage ?? 0);

  maxSize = computed(() => formatAiFileSize(this.config()?.maxSize ?? 0));

  uploading = computed(() => this.attachments().some(attachment => attachment.status === 'uploading'));

  hasText = signal(false);

  dragging = signal(false);

  flying = signal(false);

  private dropTarget: HTMLElement;
  private dragDepth = 0;
  private unlisten: Array<() => void> = [];
  private flyTimer: ReturnType<typeof setTimeout>;
  private destroyed = false;

  micPlaceholder(): string | null {
    switch (this.micState()) {
      case 'wait':
        return this.translate.instant('ai-assistant.dictation.waiting-placeholder');
      case 'on':
        return this.translate.instant(this.micHeld() ? 'ai-assistant.dictation.held-placeholder' : 'ai-assistant.dictation.listening-placeholder');
      case 'quiet':
        return this.translate.instant('ai-assistant.dictation.nothing-heard');
      default:
        return null;
    }
  }

  get canSend(): boolean {
    const ready = this.attachments().some(attachment => attachment.status === 'ready');
    return !this.blocked && (!this.loading || this.sendWhileWorking) && !this.uploading() && (!!this.message.value?.trim() || ready || !!this.quote);
  }

  private hasContent(): boolean {
    return this.hasText() || this.attachments().some(attachment => attachment.status === 'ready');
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes.dropZone) {
      this.listenForDrops(this.dropZone ?? this.host.nativeElement);
    }
    if (changes.suggestion) {
      setTimeout(() => this.fitGhost());
    }
  }

  ngAfterViewInit(): void {
    this.removeSlash = this.slash.addComposer({
      field: () => this.textarea?.nativeElement,
      focusEnd: () => {
        const field = this.textarea?.nativeElement;
        field.focus();
        field.selectionStart = field.selectionEnd = field.value.length;
      }
    });
    if (!this.dropTarget) {
      this.listenForDrops(this.host.nativeElement);
    }
    this.dictation.getInfo().pipe(take(1)).subscribe();
    this.removeDictation = this.dictation.addComposer({
      element: () => this.host.nativeElement.querySelector('.composer-field') as HTMLElement,
      hasFocus: () => this.host.nativeElement.contains(document.activeElement),
      toggle: () => this.toggleDictation()
    });
    const field = this.textarea?.nativeElement;
    if (field) {
      ['keyup', 'pointerup', 'select'].forEach(type => this.unlistenField.push(this.renderer.listen(field, type, () => this.caretMoved())));
      if ('ResizeObserver' in window) {
        const observer = new ResizeObserver(() => this.placeMirror());
        observer.observe(field);
        this.unlistenField.push(() => observer.disconnect());
      }
      this.unlistenField.push(this.renderer.listen(field, 'scroll', () => {
        this.edge();
        this.syncMirrorScroll();
      }));
    }
    document.addEventListener('visibilitychange', this.onVisibility);
    setTimeout(() => this.resize());
  }

  private unlistenField: Array<() => void> = [];

  ngOnDestroy(): void {
    this.removeSlash?.();
    this.removeDictation?.();
    this.unlistenField.forEach(unlisten => unlisten());
    document.removeEventListener('visibilitychange', this.onVisibility);
    clearTimeout(this.hiddenTimer);
    this.abortDictation();
    this.stopMeter();
    clearTimeout(this.heldTimer);
    this.destroyed = true;
    clearTimeout(this.flyTimer);
    this.stopListening();
    this.clearAttachments(true);
  }

  openShortcuts(event: MouseEvent): void {
    const from = event.currentTarget as HTMLElement;
    if (this.dialog.openDialogs.some(open => open.componentInstance instanceof AiShortcutsDialogComponent)) {
      return;
    }
    this.dialog.open(AiShortcutsDialogComponent, {panelClass: ['tb-dialog', 'tb-ai-keys-dialog'], autoFocus: 'dialog', restoreFocus: true})
      .afterClosed().subscribe(() => from?.focus({preventScroll: true}));
  }

  onKeydown(event: KeyboardEvent): void {
    if (this.micState() === 'quiet') {
      this.micState.set('idle');
      if (event.key === 'Escape') {
        event.preventDefault();
        return;
      }
    }
    if (event.key === 'Tab' && !event.shiftKey && this.suggestion && !this.message.value && !this.listening()) {
      event.preventDefault();
      this.setValue(this.suggestion);
      return;
    }
    if (event.key === 'Escape' && this.listening()) {
      event.preventDefault();
      this.stopDictation();
      return;
    }
    if (event.key === 'Escape' && this.working) {
      event.preventDefault();
      if (!event.repeat && performance.now() - this.escAt > ESC_GAP) {
        this.stop();
      }
      return;
    }
    if (event.key === 'Escape' && this.slim) {
      event.preventDefault();
      this.textarea?.nativeElement.blur();
      return;
    }
    if (event.key === 'Enter' && (!event.shiftKey || event.metaKey || event.ctrlKey)) {
      event.preventDefault();
      this.send();
    }
  }

  onInput(): void {
    this.hasText.set(!!this.message.value);
    if (!this.committing && this.listening() && this.base && this.textarea?.nativeElement.value !== this.placed) {
      this.abortDictation();
    } else if (this.micState() === 'quiet') {
      this.micState.set('idle');
    }
    this.resize();
  }

  send(): void {
    this.abortDictation();
    const msg = this.message.value?.trim() ?? '';
    const ready = this.attachments().filter(attachment => attachment.status === 'ready');
    if ((this.loading && !this.sendWhileWorking) || this.uploading() || (!msg && !ready.length && !this.quote)) {
      return;
    }
    this.fly();
    this.clearText();
    this.clearAttachments(false);
    const sent: AiPromptMessage = {message: msg, resources: ready.map(attachment => attachment.resource)};
    if (this.quote) {
      sent.quote = this.quote;
    }
    this.messageSent.emit(sent);
  }

  reset(): void {
    this.clearText();
    this.clearAttachments(true);
  }

  restoreAttachments(resources: AiResourceInfo[]): void {
    const kept = untracked(() => this.attachments());
    const missing = (resources ?? []).filter(resource => !kept.some(attachment => attachment.resource?.id === resource.id));
    for (const resource of missing) {
      const kind = aiAttachmentKind(resource.mediaType, resource.name);
      const key = guid();
      this.attachments.update(list => [...list, {
        key, name: resource.name, size: resource.size, icon: kind.icon, kind: kind.label, status: 'ready', progress: 100, resource
      }]);
      if (resource.mediaType?.startsWith('image/')) {
        this.aiResourceService.getUrl(resource.id).pipe(take(1)).subscribe({
          next: previewUrl => this.patch(key, {previewUrl}),
          error: () => {}
        });
      }
    }
  }

  focus(): void {
    this.textarea?.nativeElement.focus();
  }

  setValue(value: string, showStart = false): void {
    this.abortDictation();
    this.endSaid();
    this.message.setValue(value);
    this.hasText.set(!!value);
    setTimeout(() => {
      const field = this.textarea?.nativeElement;
      field?.focus({preventScroll: showStart});
      field?.setSelectionRange(field.value.length, field.value.length);
      this.resize();
      if (field && showStart) {
        field.scrollTop = 0;
      }
    });
  }

  toggleAutoApprove(event: Event): void {
    this.autoApprove = (event.target as HTMLInputElement).checked;
    this.autoApproveChange.emit(this.autoApprove);
  }

  openFilePicker(): void {
    this.fileInput?.nativeElement.click();
  }

  onFilesPicked(event: Event): void {
    const input = event.target as HTMLInputElement;
    this.addFiles(Array.from(input.files ?? []));
    input.value = '';
  }

  onPaste(event: ClipboardEvent): void {
    const clipboard = event.clipboardData;
    const files = Array.from(clipboard?.files ?? []);
    if (files.length && !clipboard.types.includes('text/plain') && this.attachEnabled()) {
      event.preventDefault();
      this.addFiles(files.map(namePastedImage));
    }
  }

  removeAttachment(attachment: PendingAttachment): void {
    this.discard(attachment);
    this.attachments.update(list => list.filter(candidate => candidate.key !== attachment.key));
  }

  meta(attachment: PendingAttachment): string {
    if (attachment.status === 'error') {
      return attachment.reason;
    }
    if (attachment.status === 'uploading') {
      return this.translate.instant('ai-assistant.attachment-uploading', {progress: attachment.progress});
    }
    const fact = aiResourceFact(attachment.resource?.facts, this.translate);
    return `${this.translate.instant(attachment.kind)} · ${fact ?? formatAiFileSize(attachment.size)}`;
  }

  addFiles(files: File[]): void {
    const config = this.config();
    if (!config || !files.length) {
      return;
    }
    for (const file of files) {
      const accepted = this.attachments().filter(attachment => attachment.status !== 'error').length;
      if (accepted >= config.maxPerMessage) {
        this.refuse(file, this.translate.instant('ai-assistant.attachment-over-limit', {count: config.maxPerMessage}));
      } else if (!isAiAttachmentAccepted(file, config.extensions)) {
        this.refuse(file, this.translate.instant('ai-assistant.attachment-unsupported'));
      } else {
        this.prepare(file, config);
      }
    }
  }

  private refuse(file: File, reason: string): void {
    this.attachments.update(list => [...list, {
      ...this.describe(file, file.type),
      status: 'error',
      progress: 0,
      reason
    }]);
  }

  private describe(file: File, mediaType: string): Pick<PendingAttachment, 'key' | 'name' | 'size' | 'icon' | 'kind'> {
    const kind = aiAttachmentKind(mediaType, file.name);
    return {key: guid(), name: file.name, size: file.size, icon: kind.icon, kind: kind.label};
  }

  private async prepare(original: File, config: AiResourceConfig): Promise<void> {
    const attachment: PendingAttachment = {
      ...this.describe(original, original.type || config.mediaTypes[0]),
      status: 'uploading',
      progress: 0
    };
    this.attachments.update(list => [...list, attachment]);
    let file: File;
    let failure: string;
    if (isAiSvg(original)) {
      try {
        file = await svgToAiImage(original, config.maxSize);
      } catch {
        failure = this.translate.instant('ai-assistant.attachment-svg-failed');
      }
    } else {
      try {
        file = await fitAiImage(original, config.maxSize);
      } catch {
        file = original;
      }
    }
    if (this.destroyed || !this.attachments().some(candidate => candidate.key === attachment.key)) {
      return;
    }
    if (failure) {
      this.patch(attachment.key, {status: 'error', reason: failure});
      return;
    }
    if (file.size > config.maxSize) {
      this.patch(attachment.key, {
        status: 'error',
        reason: this.translate.instant('ai-assistant.attachment-larger-than', {size: formatAiFileSize(config.maxSize)})
      });
      return;
    }
    this.startUpload(attachment.key, file, config);
  }

  private startUpload(key: string, file: File, config: AiResourceConfig): void {
    const previewUrl = AI_IMAGE_MEDIA_TYPES.includes(file.type) ? URL.createObjectURL(file) : undefined;
    this.patch(key, {...this.describe(file, file.type || config.mediaTypes[0]), key, previewUrl});
    const upload = this.aiResourceService.upload(file).subscribe({
      next: event => {
        if (event.type === 'progress') {
          this.patch(key, {progress: event.progress});
        } else {
          if (previewUrl) {
            this.aiResourceService.rememberUrl(event.resource.id, previewUrl, file.size);
          }
          this.patch(key, {status: 'ready', resource: event.resource, progress: 100});
        }
      },
      error: error => this.patch(key, {status: 'error', reason: this.errorMessage(error)})
    });
    this.patch(key, {upload});
  }

  private patch(key: string, changes: Partial<PendingAttachment>): void {
    this.attachments.update(list => list.map(attachment => attachment.key === key ? {...attachment, ...changes} : attachment));
  }

  private fly(): void {
    this.flying.set(false);
    clearTimeout(this.flyTimer);
    requestAnimationFrame(() => {
      this.flying.set(true);
      this.flyTimer = setTimeout(() => this.flying.set(false), FLY_DURATION);
    });
  }

  private resize(): void {
    const field = this.textarea?.nativeElement;
    if (!field) {
      return;
    }
    if (!field.value) {
      field.style.height = '';
      this.edge();
      this.fitGhost();
      return;
    }
    const cap = this.docked ? Math.min(160, Math.round(innerHeight * 0.3)) : Math.min(this.pinned ? 240 : 220, Math.round(innerHeight * 0.4));
    field.style.height = 'auto';
    field.style.height = Math.min(field.scrollHeight, cap) + 'px';
    this.edge();
    this.fitGhost();
  }

  private edge(): void {
    const field = this.textarea?.nativeElement;
    const composer = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-composer');
    if (!field || !composer) {
      return;
    }
    const more = field.scrollHeight > field.clientHeight + 1;
    composer.classList.toggle('scrolls', more);
    composer.dataset.at = !more ? '' : field.scrollTop <= 1 ? 'top'
      : field.scrollTop + field.clientHeight >= field.scrollHeight - 1 ? 'bottom' : 'mid';
  }

  takeSuggestion(): void {
    if (this.suggestion && !this.message.value && !this.listening()) {
      this.setValue(this.suggestion);
    }
  }

  toggleDictation(): void {
    if (this.listening()) {
      this.stopDictation();
    } else {
      this.startDictation();
    }
  }

  onMicClick(event: MouseEvent): void {
    event.stopPropagation();
    if (this.clickFromPress) {
      this.clickFromPress = false;
      return;
    }
    if (this.pressed) {
      return;
    }
    this.toggleDictation();
  }

  onMicTouchStart(event: TouchEvent): void {
    if (event.cancelable) {
      event.preventDefault();
    }
  }

  onMicPointerDown(event: PointerEvent): void {
    this.clickFromPress = false;
    const touch = event.pointerType === 'touch';
    if (touch && this.listening()) {
      this.stopDictation();
      return;
    }
    if (event.button !== 0 || event.ctrlKey || this.listening()) {
      return;
    }
    this.clickFromPress = true;
    this.pressed = true;
    this.pressAt = performance.now();
    this.pressTouch = touch;
    this.startDictation(!touch);
    this.capturePointer(event);
    clearTimeout(this.heldTimer);
    this.heldTimer = setTimeout(() => this.holdIfLive(), HOLD_MS);
  }

  onMicPointerUp(event?: PointerEvent): void {
    if (event?.pointerType === 'touch' && this.pressTouch) {
      return;
    }
    this.releasePress();
  }

  onMicTouchEnd(): void {
    if (this.pressTouch) {
      this.releasePress();
    }
  }

  onMicTouchCancel(): void {
    if (this.pressTouch) {
      this.cancelPress();
    }
  }

  private releasePress(): void {
    if (!this.pressed) {
      return;
    }
    clearTimeout(this.heldTimer);
    const held = this.micHeld();
    this.micHeld.set(false);
    if (held && this.micState() === 'on') {
      this.stopDictation();
    } else if (held) {
      this.armQuiet();
    }
    setTimeout(() => this.pressed = false);
  }

  onMicPointerCancel(event?: PointerEvent): void {
    if (event?.pointerType === 'touch' && this.pressTouch) {
      return;
    }
    this.cancelPress();
  }

  private cancelPress(): void {
    if (!this.pressed) {
      return;
    }
    clearTimeout(this.heldTimer);
    this.pressed = false;
    if (this.micHeld()) {
      this.micHeld.set(false);
      this.armQuiet();
    }
  }

  private capturePointer(event: PointerEvent): void {
    try {
      (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
    } catch {
      return;
    }
  }

  private holdIfLive(): void {
    const elapsed = performance.now() - this.pressAt;
    if (this.pressed && this.micState() === 'on' && elapsed >= HOLD_MS && elapsed <= HOLD_LIVE_MS) {
      this.micHeld.set(true);
      clearTimeout(this.quietTimer);
    }
  }

  onMicContextMenu(event: MouseEvent): void {
    event.preventDefault();
    if ((event as PointerEvent).pointerType === 'touch') {
      return;
    }
    this.openMicMenu();
  }

  openMicMenu(): void {
    this.micMenuTrigger?.openMenu();
  }

  pickerHidden(): boolean {
    const pick = this.host.nativeElement.querySelector<HTMLElement>('.composer-mic-pick');
    return !pick?.offsetWidth;
  }

  onMicMenuOpened(): void {
    this.micMenuOpen.set(true);
    this.loadDevices().then(() => this.startMeter());
  }

  onMicMenuClosed(): void {
    this.micMenuOpen.set(false);
    this.stopMeter();
    this.micButton?.nativeElement.focus({preventScroll: true});
  }

  pickDevice(device: {deviceId: string; label: string}): void {
    const was = this.deviceId;
    this.deviceId = device.deviceId || null;
    this.micDeviceName.set(device.label);
    this.storeDevice();
    const name = device.label || this.translate.instant('ai-assistant.dictation.default-microphone');
    if (this.listening() && was !== this.deviceId) {
      const base = this.base;
      const placed = this.placed;
      this.run?.abort();
      this.run = null;
      this.base = base;
      this.placed = placed;
      this.openRun();
    }
    this.micLive.set(this.translate.instant('ai-assistant.dictation.microphone-is', {name}));
  }

  isCurrentDevice(device: {deviceId: string}): boolean {
    const current = this.deviceId ?? this.micDevices()[0]?.deviceId ?? '';
    return device.deviceId === current;
  }

  private startDictation(focusField = true): void {
    const field = this.textarea?.nativeElement;
    if (!field || !this.micEnabled() || this.listening()) {
      return;
    }
    if (this.pendingRun) {
      this.pendingRun.abort();
      this.pendingRun = null;
      this.commit();
    }
    this.dictation.claim(this.handle);
    const a = field.selectionStart ?? field.value.length;
    const b = field.selectionEnd ?? a;
    this.base = {before: field.value.slice(0, a), after: field.value.slice(b), orig: field.value};
    this.placed = field.value;
    const focused = this.host.nativeElement.contains(document.activeElement);
    if (!focused && focusField) {
      field.focus({preventScroll: true});
    }
    if (focused || focusField) {
      field.selectionStart = field.selectionEnd = this.caret = this.base.before.length;
    } else {
      this.caret = this.base.before.length;
    }
    this.micState.set('wait');
    this.micLive.set(this.translate.instant('ai-assistant.dictation.waiting'));
    document.addEventListener('selectionchange', this.onSelection);
    this.openRun();
    this.loop();
  }

  private openRun(): void {
    const run = this.dictation.open({
      ready: () => {
        if (this.run !== run) {
          return;
        }
        this.micState.set('on');
        this.holdIfLive();
        if (run.deviceLabel) {
          this.micDeviceName.set(run.deviceLabel);
        }
        this.micLive.set(this.translate.instant('ai-assistant.dictation.listening'));
        this.armQuiet();
      },
      words: (text, final) => {
        if (this.run === run || (this.run === null && this.base)) {
          this.heard(final ? text : text.replace(/([.!?])(?=[A-Z])/g, '$1 '));
        }
      },
      ended: reason => {
        if (this.run === run || this.run === null) {
          this.finishDictation(run.heardAnything, reason);
        }
      },
      failed: (failure, message) => {
        if (this.run === run || this.run === null) {
          this.dictationFailed(failure, message);
        }
      }
    }, this.deviceId);
    this.run = run;
  }

  private stopDictation(): void {
    if (!this.listening()) {
      return;
    }
    clearTimeout(this.quietTimer);
    this.escAt = performance.now();
    const run = this.run;
    this.run = null;
    this.endListening();
    this.micLive.set(this.translate.instant('ai-assistant.dictation.stopped'));
    if (run) {
      this.pendingRun = run;
      run.stop();
    } else {
      this.commit();
    }
  }

  private pendingRun: AiDictationRun | null = null;

  private abortDictation(): void {
    if (!this.listening() && !this.pendingRun) {
      return;
    }
    clearTimeout(this.quietTimer);
    this.run?.abort();
    this.pendingRun?.abort();
    this.run = null;
    this.pendingRun = null;
    this.base = null;
    this.endSaid();
    if (this.listening()) {
      this.endListening();
      this.micLive.set(this.translate.instant('ai-assistant.dictation.stopped'));
    }
  }

  private endListening(): void {
    if (!this.base) {
      this.endSaid();
    }
    document.removeEventListener('selectionchange', this.onSelection);
    this.micState.set('idle');
    this.micHeld.set(false);
    this.dictation.release(this.handle);
    cancelAnimationFrame(this.frame);
    const composer = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-composer');
    composer?.classList.remove('mic-heard');
    composer?.style.setProperty('--lvl', '0');
  }

  private finishDictation(heardAnything: boolean, reason: string): void {
    this.pendingRun = null;
    const nothing = !heardAnything && !!this.base && this.placed === this.base.orig;
    if (this.listening()) {
      this.endListening();
      this.micLive.set(this.translate.instant('ai-assistant.dictation.stopped'));
    }
    this.commit();
    this.endSaid();
    if (reason === 'silence' || (nothing && reason === 'idle')) {
      this.micState.set('quiet');
      this.micLive.set(this.translate.instant('ai-assistant.dictation.nothing-heard'));
    }
  }

  private dictationFailed(failure: AiDictationFailure, message?: string): void {
    const base = this.base;
    this.pendingRun = null;
    this.run = null;
    this.base = null;
    if (this.listening()) {
      this.endListening();
    }
    this.endSaid();
    if (base && this.textarea?.nativeElement.value === this.placed) {
      this.base = base;
      this.commit();
    }
    if (failure === 'dismissed') {
      return;
    }
    if (failure === 'disabled') {
      this.dictation.turnedOff();
      return;
    }
    const why = this.translate.instant(MIC_WHY[failure] ?? 'ai-assistant.dictation.why-stopped');
    if (failure === 'not-allowed' || failure === 'audio-capture') {
      this.micState.set('blocked');
      this.micWhy.set(why);
      this.watchBack(failure);
    }
    this.micLive.set(why);
    this.store.dispatch(new ActionNotificationShow(aiToast(why, 'error')));
  }

  private watchBack(failure: AiDictationFailure): void {
    const back = (said: string) => {
      if (this.micState() !== 'blocked' || this.destroyed) {
        return;
      }
      this.micState.set('idle');
      this.micLive.set(this.translate.instant(said));
    };
    const media = navigator.mediaDevices;
    if (failure === 'audio-capture' && media?.addEventListener) {
      const changed = () => media.enumerateDevices().then(list => {
        const any = list.some(device => device.kind === 'audioinput');
        if (this.micState() !== 'blocked' || any) {
          media.removeEventListener('devicechange', changed);
        }
        if (any) {
          back('ai-assistant.dictation.microphone-connected');
        }
      });
      media.addEventListener('devicechange', changed);
      return;
    }
    navigator.permissions?.query({name: 'microphone' as PermissionName}).then(status => {
      status.onchange = () => {
        if (status.state !== 'denied') {
          status.onchange = null;
          back('ai-assistant.dictation.microphone-allowed');
        }
      };
    }).catch(() => {});
  }

  private armQuiet(): void {
    clearTimeout(this.quietTimer);
    if (this.micState() !== 'on' || this.micHeld()) {
      return;
    }
    this.quietTimer = setTimeout(() => {
      if (this.micState() !== 'on') {
        return;
      }
      if (!this.run?.heardAnything && this.base && this.placed === this.base.orig) {
        const base = this.base;
        this.abortDictation();
        this.base = base;
        this.commit();
        this.micState.set('quiet');
        this.micLive.set(this.translate.instant('ai-assistant.dictation.nothing-heard'));
        return;
      }
      this.stopDictation();
    }, QUIET_MS);
  }

  private heard(text: string): void {
    const field = this.textarea?.nativeElement;
    if (!field || !this.base || field.value !== this.placed) {
      return;
    }
    if (this.listening() && document.activeElement === field && (field.selectionStart !== this.caret || field.selectionEnd !== this.caret)) {
      this.caretMoved();
      return;
    }
    let said = text.replace(/[ \t]+/g, ' ').replace(/ *\n */g, '\n').trim();
    if (!said) {
      return;
    }
    const {before, after} = this.base;
    if (!before.trim() || /[.!?]\s*$/.test(before)) {
      said = said[0].toUpperCase() + said.slice(1);
    }
    const lead = before && !/\s$/.test(before) ? ' ' : '';
    const tail = after && !/^\s/.test(after) ? ' ' : '';
    const next = before + lead + said + tail + after;
    if (next === field.value) {
      return;
    }
    const prev = field.value;
    const end = (before + lead + said).length;
    let from = 0;
    while (from < end && prev[from] === next[from]) {
      from++;
    }
    if (from < end && !/\s/.test(next[from])) {
      while (from > before.length && !/\s/.test(next[from - 1])) {
        from--;
      }
    }
    field.value = this.placed = next;
    this.message.setValue(next, {emitEvent: false});
    this.hasText.set(!!next);
    if (document.activeElement === field) {
      field.selectionStart = field.selectionEnd = end;
    }
    this.caret = end;
    if (!after) {
      field.scrollTop = field.scrollHeight;
    }
    this.resize();
    this.drawSaid(from, end);
    this.armQuiet();
  }

  private caretMoved(): void {
    const field = this.textarea?.nativeElement;
    if (!this.listening() || !field || document.activeElement !== field || !this.base || field.value !== this.placed) {
      return;
    }
    if (field.selectionStart === this.caret && field.selectionEnd === this.caret) {
      return;
    }
    const base = this.base;
    clearTimeout(this.quietTimer);
    this.run?.abort();
    this.run = null;
    this.endListening();
    this.micLive.set(this.translate.instant('ai-assistant.dictation.stopped'));
    this.base = base;
    this.commit();
    this.endSaid();
  }

  private commit(): void {
    const field = this.textarea?.nativeElement;
    const base = this.base;
    this.base = null;
    if (!field || !base || field.value !== this.placed || !this.host.nativeElement.contains(document.activeElement)) {
      this.endSaid();
      return;
    }
    const inField = document.activeElement === field;
    const s0 = field.selectionStart;
    const s1 = field.selectionEnd;
    const moved = inField && (s0 !== this.caret || s1 !== this.caret);
    const from = base.before.length;
    const to = base.orig.length - base.after.length;
    if (this.placed === base.orig) {
      if (inField && !moved) {
        field.selectionStart = from;
        field.selectionEnd = to;
      }
      this.endSaid();
      return;
    }
    const words = this.placed.slice(from, this.placed.length - base.after.length);
    const back = document.activeElement as HTMLElement;
    this.committing = true;
    field.value = base.orig;
    field.selectionStart = from;
    field.selectionEnd = to;
    if (back !== field) {
      field.focus({preventScroll: true});
    }
    let ok = false;
    try {
      ok = document.execCommand('insertText', false, words);
    } catch {
      ok = false;
    }
    if (!ok || field.value !== this.placed) {
      field.value = this.placed;
    }
    this.committing = false;
    this.message.setValue(field.value, {emitEvent: false});
    this.hasText.set(!!field.value);
    field.selectionStart = moved ? s0 : this.caret;
    field.selectionEnd = moved ? s1 : this.caret;
    if (back && back !== field && back !== document.body && back.isConnected) {
      back.focus({preventScroll: true});
    }
    this.endSaid();
    this.resize();
  }

  private loop(): void {
    cancelAnimationFrame(this.frame);
    const composer = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-composer');
    const cells = Array.from(this.host.nativeElement.querySelectorAll<HTMLElement>('.eq-cell i'));
    const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
    const level = follower();
    const bands = [follower(), follower(), follower()];
    let hears = false;
    let peaks = [0, 0, 0];
    const draw = (lit: number[]) => lit.forEach((count, column) => {
      for (let row = 0; row < 3; row++) {
        cells[column + (2 - row) * 3]?.classList.toggle('on', row < count);
      }
    });
    draw([1, 1, 1]);
    composer?.classList.remove('mic-heard');
    composer?.style.setProperty('--lvl', '0');
    const tick = () => {
      if (!this.listening()) {
        return;
      }
      const levels = this.run?.levels();
      if (levels) {
        const e = level(levels.level);
        hears = e > (hears ? 0.07 : 0.12);
        composer?.classList.toggle('mic-heard', hears);
        composer?.style.setProperty('--lvl', (calm ? 0.5 : e).toFixed(3));
        const shaped = calm ? [0.4, 0.5, 0.3] : levels.bands.map((band, i) => bands[i](band));
        peaks = peaks.map((peak, i) => Math.max(peak, shaped[i]));
        const now = performance.now();
        if (now - this.eqAt >= EQ_STEP_MS) {
          this.eqAt = now;
          draw(peaks.map(x => x < 0.3 ? 1 : x < 0.55 ? 2 : 3));
          peaks = [0, 0, 0];
        }
      }
      this.frame = requestAnimationFrame(tick);
    };
    this.frame = requestAnimationFrame(tick);
  }

  private async loadDevices(): Promise<void> {
    if (!navigator.mediaDevices?.enumerateDevices) {
      this.micDevices.set([]);
      return;
    }
    try {
      const list = (await navigator.mediaDevices.enumerateDevices()).filter(device => device.kind === 'audioinput');
      const named = list.some(device => !!device.label);
      this.micNamed.set(named);
      this.micDevices.set(list.length ? list.map(device => ({deviceId: device.deviceId, label: device.label})) : [{deviceId: '', label: ''}]);
      const current = list.find(device => device.deviceId === this.deviceId);
      if (current?.label) {
        this.micDeviceName.set(current.label);
      }
    } catch {
      this.micDevices.set([{deviceId: '', label: ''}]);
    }
  }

  private async startMeter(): Promise<void> {
    this.stopMeter();
    await new Promise(resolve => requestAnimationFrame(resolve));
    document.querySelector<HTMLElement>('.tb-ai-mic-menu [aria-checked="true"]')?.focus();
    const meter = document.querySelector<HTMLElement>('.tb-ai-mic-menu .mic-meter');
    if (!meter || !this.micNamed()) {
      return;
    }
    const cells = Array.from(meter.querySelectorAll<HTMLElement>('i'));
    let read: (() => number) | null = null;
    if (this.listening()) {
      read = () => this.run?.levels()?.level ?? 0;
    } else {
      try {
        const stream = await navigator.mediaDevices.getUserMedia(aiMicConstraints(this.deviceId));
        if (!this.micMenuTrigger?.menuOpen) {
          stream.getTracks().forEach(track => track.stop());
          return;
        }
        this.meterStream = stream;
        const context = new AudioContext();
        this.meterContext = context;
        const level = new AiDictationMeter(context, context.createMediaStreamSource(stream));
        read = () => level.read().level;
      } catch {
        return;
      }
    }
    let at = 0;
    let value = 0;
    const tick = () => {
      const now = performance.now();
      const x = read();
      value += (x - value) * (x > value ? 0.5 : 0.12);
      if (now - at >= EQ_STEP_MS) {
        at = now;
        const lit = Math.max(1, Math.round(Math.min(1, value * 1.25) * cells.length));
        cells.forEach((cell, i) => cell.classList.toggle('on', i < lit));
      }
      this.meterFrame = requestAnimationFrame(tick);
    };
    this.meterFrame = requestAnimationFrame(tick);
  }

  private stopMeter(): void {
    cancelAnimationFrame(this.meterFrame);
    this.meterStream?.getTracks().forEach(track => track.stop());
    this.meterStream = null;
    this.meterContext?.close().catch(() => {});
    this.meterContext = null;
  }

  private storeDevice(): void {
    try {
      if (this.deviceId) {
        localStorage.setItem(MIC_KEY, this.deviceId);
      } else {
        localStorage.removeItem(MIC_KEY);
      }
    } catch {
      return;
    }
  }

  private storedDevice(): string | null {
    try {
      return localStorage.getItem(MIC_KEY);
    } catch {
      return null;
    }
  }

  private drawSaid(from: number, to: number): void {
    const mirror = this.host.nativeElement.querySelector<HTMLElement>('.composer-said');
    const field = this.textarea?.nativeElement;
    if (!mirror || !field || matchMedia('(prefers-reduced-motion: reduce)').matches) {
      return;
    }
    const now = performance.now();
    const value = field.value;
    this.saidRuns = this.saidRuns.filter(run => now - run.t < SAID_MS && run.b <= from);
    if (to > from) {
      this.saidRuns.push({a: from, b: to, t: now});
    }
    mirror.replaceChildren();
    let at = 0;
    for (const run of this.saidRuns) {
      mirror.append(value.slice(at, run.a));
      const word = document.createElement('i');
      word.style.animationDelay = Math.round(run.t - now) + 'ms';
      word.textContent = value.slice(run.a, run.b);
      mirror.append(word);
      at = run.b;
    }
    mirror.append(value.slice(at) + '\u200b');
    const composer = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-composer');
    if (!composer?.classList.contains('saying')) {
      composer?.classList.add('saying');
    }
    this.placeMirror();
  }

  private placeMirror(): void {
    const mirror = this.host.nativeElement.querySelector<HTMLElement>('.composer-said');
    const field = this.textarea?.nativeElement;
    const composer = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-composer');
    if (!mirror || !field || !composer?.classList.contains('saying')) {
      return;
    }
    const style = getComputedStyle(field);
    Object.assign(mirror.style, {
      left: field.offsetLeft + 'px',
      top: field.offsetTop + 'px',
      width: field.clientWidth + 'px',
      height: field.clientHeight + 'px',
      padding: style.padding,
      fontFamily: style.fontFamily,
      fontSize: style.fontSize,
      fontWeight: style.fontWeight,
      lineHeight: style.lineHeight,
      letterSpacing: style.letterSpacing,
      maskImage: style.maskImage,
      webkitMaskImage: style.webkitMaskImage
    });
    mirror.scrollTop = field.scrollTop;
  }

  private syncMirrorScroll(): void {
    const mirror = this.host.nativeElement.querySelector<HTMLElement>('.composer-said');
    if (mirror && this.textarea) {
      const style = getComputedStyle(this.textarea.nativeElement);
      mirror.scrollTop = this.textarea.nativeElement.scrollTop;
      mirror.style.maskImage = style.maskImage;
      mirror.style.webkitMaskImage = style.webkitMaskImage;
    }
  }

  private endSaid(): void {
    const composer = this.host.nativeElement.querySelector<HTMLElement>('.tb-ai-composer');
    composer?.classList.remove('saying');
    this.host.nativeElement.querySelector<HTMLElement>('.composer-said')?.replaceChildren();
    this.saidRuns = [];
  }

  ghostHead(): string {
    const text = this.suggestion ?? '';
    const space = text.lastIndexOf(' ');
    return space < 0 ? '' : text.slice(0, space + 1);
  }

  ghostLast(): string {
    const text = this.suggestion ?? '';
    return text.slice(text.lastIndexOf(' ') + 1);
  }

  private fitGhost(): void {
    const ghost = this.host.nativeElement.querySelector<HTMLElement>('.composer-ghost');
    const words = ghost?.firstElementChild as HTMLElement | null;
    const key = ghost?.querySelector<HTMLElement>('kbd');
    if (!ghost || !words || !key) {
      this.ghostTight.set(false);
      return;
    }
    ghost.classList.remove('tight');
    const wrap = ghost.style.whiteSpace;
    ghost.style.whiteSpace = 'nowrap';
    const keyWidth = key.getBoundingClientRect().width + parseFloat(getComputedStyle(key).marginLeft || '0');
    const wordsWidth = words.getBoundingClientRect().width - (words.contains(key) ? keyWidth : 0);
    ghost.style.whiteSpace = wrap;
    const tight = wordsWidth <= ghost.clientWidth && wordsWidth + keyWidth > ghost.clientWidth;
    ghost.classList.toggle('tight', tight);
    this.ghostTight.set(tight);
  }

  private clearText(): void {
    this.endSaid();
    this.message.reset('');
    this.hasText.set(false);
    setTimeout(() => this.resize());
  }

  private clearAttachments(discard: boolean): void {
    const attachments = untracked(() => this.attachments());
    if (!attachments.length) {
      return;
    }
    attachments
      .filter(attachment => discard || attachment.status !== 'ready')
      .forEach(attachment => this.discard(attachment));
    this.attachments.set([]);
  }

  private discard(attachment: PendingAttachment): void {
    attachment.upload?.unsubscribe();
    if (attachment.resource) {
      this.aiResourceService.delete(attachment.resource.id).subscribe({error: () => {}});
    }
    if (attachment.previewUrl) {
      URL.revokeObjectURL(attachment.previewUrl);
    }
  }

  private errorMessage(error: unknown): string {
    const message = aiServerMessage(error);
    return message ? this.sanitizer.sanitize(SecurityContext.HTML, message) ?? message : this.translate.instant('ai-assistant.attachment-failed');
  }

  private listenForDrops(target: HTMLElement): void {
    this.stopListening();
    this.dropTarget = target;
    const hasFiles = (event: DragEvent) => Array.from(event.dataTransfer?.types ?? []).includes('Files');
    this.unlisten = [
      this.renderer.listen(target, 'dragenter', (event: DragEvent) => {
        if (!hasFiles(event) || !this.attachEnabled()) {
          return;
        }
        event.preventDefault();
        if (this.dragDepth++ === 0) {
          this.dragging.set(true);
        }
      }),
      this.renderer.listen(target, 'dragover', (event: DragEvent) => {
        if (hasFiles(event) && this.attachEnabled()) {
          event.preventDefault();
          event.dataTransfer.dropEffect = 'copy';
        }
      }),
      this.renderer.listen(target, 'dragleave', (event: DragEvent) => {
        if (hasFiles(event) && this.dragDepth > 0 && --this.dragDepth === 0) {
          this.dragging.set(false);
        }
      }),
      this.renderer.listen(target, 'drop', (event: DragEvent) => {
        if (!hasFiles(event) || !this.attachEnabled()) {
          return;
        }
        event.preventDefault();
        this.dragDepth = 0;
        this.dragging.set(false);
        this.addFiles(Array.from(event.dataTransfer.files ?? []));
      })
    ];
  }

  private stopListening(): void {
    this.unlisten.forEach(unlisten => unlisten());
    this.unlisten = [];
    this.dragDepth = 0;
    this.dragging.set(false);
  }

}
