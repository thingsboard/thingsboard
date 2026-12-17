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
  viewChild,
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
import { MatMenuTrigger } from '@angular/material/menu';
import { AiComposerDictation, AiMicDevice } from '@home/components/ai/ai-composer-dictation';
import { AiResourceService } from '@core/http/ai-resource.service';
import { AI_IMAGE_MEDIA_TYPES, AiLinesQuote, AiPromptMessage, AiResourceConfig, AiResourceInfo, aiQuoteText } from '@shared/models/ai-chat.models';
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
const ESC_GAP = 500;

@Component({
  changeDetection: ChangeDetectionStrategy.OnPush,
  selector: 'tb-ai-prompt-input',
  templateUrl: './ai-prompt-input.component.html',
  styleUrls: ['./ai-prompt-input.component.scss'],
  standalone: false,
  providers: [AiComposerDictation]
})
export class AiPromptInputComponent implements OnChanges, AfterViewInit, OnDestroy {

  private static lengthIds = 0;

  readonly lengthId = 'composer-length-' + (++AiPromptInputComponent.lengthIds);

  readonly fileName = aiFileName;

  private aiResourceService = inject(AiResourceService);
  private translate = inject(TranslateService);
  private sanitizer = inject(DomSanitizer);
  private renderer = inject(Renderer2);
  private dialog = inject(MatDialog);
  private host = inject<ElementRef<HTMLElement>>(ElementRef);
  readonly dictation = inject(AiComposerDictation);

  readonly micMenuTrigger = viewChild<MatMenuTrigger>('micMenuTrigger');
  readonly micMenuOpen = signal(false);
  private micButton = viewChild<ElementRef<HTMLButtonElement>>('mic');
  private composerBox = viewChild<ElementRef<HTMLElement>>('composer');
  private fieldBox = viewChild<ElementRef<HTMLElement>>('fieldBox');
  private eqCell = viewChild<ElementRef<HTMLElement>>('eq');
  private said = viewChild<ElementRef<HTMLElement>>('said');
  private ghost = viewChild<ElementRef<HTMLElement>>('ghost');
  private menuOpener: HTMLElement | null = null;

  scrolls = signal(false);
  scrollAt = signal('');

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

  @Input() toastTarget: string | undefined;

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

  maxMessageLength = computed(() => this.config()?.maxMessageLength ?? 0);

  textLength = signal(0);

  uploading = computed(() => this.attachments().some(attachment => attachment.status === 'uploading'));

  hasText = signal(false);

  dragging = signal(false);

  flying = signal(false);

  private dropTarget: HTMLElement;
  private dragDepth = 0;
  private unlisten: Array<() => void> = [];
  private flyTimer: ReturnType<typeof setTimeout>;
  private destroyed = false;

  get showGhost(): boolean {
    return !!this.suggestion && !this.hasText() && !this.dictation.listening() && this.dictation.state() !== 'quiet';
  }

  get canSend(): boolean {
    const ready = this.attachments().some(attachment => attachment.status === 'ready');
    return !this.blocked && (!this.loading || this.sendWhileWorking) && !this.uploading() && !this.tooLong
      && (!!this.message.value?.trim() || ready || !!this.quote);
  }

  get sentLength(): number {
    const length = this.textLength();
    return this.quote ? aiQuoteText(this.quote, ' '.repeat(length)).length : length;
  }

  get tooLong(): boolean {
    return this.maxMessageLength() > 0 && this.sentLength > this.maxMessageLength();
  }

  get describedBy(): string | null {
    const ids = [this.showGhost ? 'composer-suggestion' : null, this.showsLength ? this.lengthId : null].filter(id => !!id);
    return ids.length ? ids.join(' ') : null;
  }

  get showsLength(): boolean {
    return this.maxMessageLength() > 0 && this.sentLength >= this.maxMessageLength() * 0.9;
  }

  private hasContent(): boolean {
    return this.hasText() || this.attachments().some(attachment => attachment.status === 'ready');
  }

  ngOnChanges(changes: SimpleChanges): void {
    if (changes.dropZone) {
      this.listenForDrops(this.dropZone ?? this.host.nativeElement);
    }
    if (changes.suggestion) {
      setTimeout(() => this.resize());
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
    this.dictation.attach({
      field: () => this.textarea?.nativeElement,
      area: () => this.fieldBox()?.nativeElement,
      composer: () => this.composerBox()?.nativeElement,
      eqCells: () => Array.from(this.eqCell()?.nativeElement.children ?? []) as HTMLElement[],
      mirror: () => this.said()?.nativeElement,
      hasFocus: () => this.host.nativeElement.contains(document.activeElement),
      written: value => {
        this.message.setValue(value, {emitEvent: false});
        this.hasText.set(!!value);
        this.textLength.set(value?.trim().length ?? 0);
      },
      resize: () => this.resize(),
      toastTarget: () => this.toastTarget
    });
    const field = this.textarea?.nativeElement;
    if (field) {
      ['keyup', 'pointerup', 'select'].forEach(type => this.unlistenField.push(this.renderer.listen(field, type, () => this.dictation.caretMoved())));
      if ('ResizeObserver' in window) {
        let width = field.clientWidth;
        const observer = new ResizeObserver(() => {
          this.dictation.placeMirror();
          if (field.clientWidth !== width) {
            width = field.clientWidth;
            this.resize();
          }
        });
        observer.observe(field);
        this.unlistenField.push(() => observer.disconnect());
      }
      this.unlistenField.push(this.renderer.listen(field, 'scroll', () => {
        this.edge();
        this.dictation.syncMirrorScroll();
      }));
    }
    setTimeout(() => this.resize());
  }

  private unlistenField: Array<() => void> = [];

  ngOnDestroy(): void {
    this.removeSlash?.();
    this.unlistenField.forEach(unlisten => unlisten());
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

  keepFieldFocused(event: MouseEvent): void {
    const field = this.textarea?.nativeElement;
    if (event.button !== 0 || !field || event.target === field || document.activeElement !== field) {
      return;
    }
    event.preventDefault();
  }

  onKeydown(event: KeyboardEvent): void {
    if (event.isComposing || event.keyCode === 229) {
      return;
    }
    if (this.dictation.state() === 'quiet') {
      this.dictation.clearQuiet();
      if (event.key === 'Escape') {
        event.preventDefault();
        return;
      }
    }
    if (event.key === 'Tab' && !event.shiftKey && this.suggestion && !this.message.value && !this.dictation.listening()) {
      event.preventDefault();
      this.setValue(this.suggestion);
      return;
    }
    if (event.key === 'Escape' && this.dictation.listening()) {
      event.preventDefault();
      this.dictation.stop();
      return;
    }
    if (event.key === 'Escape' && this.working) {
      event.preventDefault();
      if (!event.repeat && performance.now() - this.dictation.stoppedAt > ESC_GAP) {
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
    this.textLength.set(this.message.value?.trim().length ?? 0);
    this.dictation.edited();
    this.resize();
  }

  send(): void {
    this.dictation.abort();
    const msg = this.message.value?.trim() ?? '';
    const ready = this.attachments().filter(attachment => attachment.status === 'ready');
    if (this.blocked || (this.loading && !this.sendWhileWorking) || this.uploading() || this.tooLong || (!msg && !ready.length && !this.quote)) {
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
    this.dictation.abort();
    this.dictation.clearQuiet();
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
    this.dictation.abort();
    this.dictation.clearSaid();
    this.message.setValue(value);
    this.hasText.set(!!value);
    this.textLength.set(value?.trim().length ?? 0);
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
    const cap = this.docked ? Math.min(160, Math.round(innerHeight * 0.3)) : Math.min(this.pinned ? 240 : 220, Math.round(innerHeight * 0.4));
    field.style.maxHeight = '';
    if (!field.value) {
      field.style.height = '';
      this.fitGhost();
      this.fitFieldToGhost(field, cap);
      this.edge();
      return;
    }
    field.style.height = 'auto';
    field.style.height = Math.min(field.scrollHeight, cap) + 'px';
    this.edge();
    this.fitGhost();
  }

  private alignGhost(ghost: HTMLElement): void {
    const field = this.textarea?.nativeElement;
    const row = ghost.offsetParent as HTMLElement | null;
    if (!field || !row) {
      return;
    }
    const style = getComputedStyle(field);
    const left = field.offsetLeft + parseFloat(style.paddingLeft || '0');
    const right = row.clientWidth - (field.offsetLeft + field.offsetWidth - parseFloat(style.paddingRight || '0'));
    ghost.style.left = left + 'px';
    ghost.style.right = Math.max(0, right) + 'px';
  }

  private fitFieldToGhost(field: HTMLTextAreaElement, cap: number): void {
    const ghost = this.showGhost ? this.ghost()?.nativeElement : null;
    if (!ghost) {
      return;
    }
    ghost.style.removeProperty('-webkit-line-clamp');
    ghost.classList.remove('clamped');
    const style = getComputedStyle(field);
    const padding = parseFloat(style.paddingTop || '0') + parseFloat(style.paddingBottom || '0');
    const room = Math.max(cap, Math.round(innerHeight * 0.5)) - padding;
    if (ghost.offsetHeight > room) {
      const lineHeight = parseFloat(getComputedStyle(ghost).lineHeight) || 24;
      ghost.style.setProperty('-webkit-line-clamp', String(Math.max(1, Math.floor(room / lineHeight))));
      ghost.classList.add('clamped');
    }
    const needed = ghost.offsetHeight + padding;
    if (needed > field.clientHeight) {
      field.style.maxHeight = needed + 'px';
      field.style.height = needed + 'px';
    }
  }

  private edge(): void {
    const field = this.textarea?.nativeElement;
    if (!field) {
      return;
    }
    const more = field.scrollHeight > field.clientHeight + 1;
    this.scrolls.set(more);
    this.scrollAt.set(!more ? '' : field.scrollTop <= 1 ? 'top'
      : field.scrollTop + field.clientHeight >= field.scrollHeight - 1 ? 'bottom' : 'mid');
  }

  takeSuggestion(): void {
    if (this.suggestion && !this.message.value && !this.dictation.listening()) {
      this.setValue(this.suggestion);
    }
  }

  onMicContextMenu(event: MouseEvent): void {
    event.preventDefault();
    if ((event as PointerEvent).pointerType !== 'touch') {
      this.openMicMenu(event.currentTarget as HTMLElement);
    }
  }

  openMicMenu(opener: HTMLElement): void {
    this.menuOpener = opener;
    this.micMenuTrigger()?.openMenu();
  }

  onMicMenuClosed(): void {
    this.micMenuOpen.set(false);
    const opener = this.menuOpener ?? this.micButton()?.nativeElement;
    this.menuOpener = null;
    opener?.focus({preventScroll: true});
    if (!opener || opener.ownerDocument.activeElement !== opener) {
      this.focus();
    }
  }

  pickDevice(device: AiMicDevice): void {
    this.dictation.pickDevice(device);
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
    const ghost = this.ghost()?.nativeElement;
    const words = ghost?.firstElementChild as HTMLElement | null;
    const key = ghost?.querySelector<HTMLElement>('kbd');
    if (!ghost || !words || !key) {
      this.ghostTight.set(false);
      return;
    }
    this.alignGhost(ghost);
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
    this.dictation.clearSaid();
    this.message.reset('');
    this.hasText.set(false);
    this.textLength.set(0);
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
