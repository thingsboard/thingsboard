// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { ChangeDetectionStrategy, Component, computed, EventEmitter, inject, input, Output, Renderer2, signal, ViewContainerRef } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { AiQuestion, AiQuestionAnswer, AiQuestionKind } from '@shared/models/solution-creator.models';
import { TbPopoverService } from '@shared/components/popover.service';
import {
  aiColorOf,
  aiIsFree,
  aiIsNumber,
  aiKindOf,
  aiLocale,
  aiNumberReady,
  aiSayNumber
} from '@home/components/ai/ai-question.models';
import { aiColorAnswer, aiColorReady } from '@home/components/ai/ai-color-field.component';
import { AiDatePanelComponent, AiPickedDay } from '@home/components/ai/ai-date-panel.component';

const MULTI_SEPARATOR = ', ';

export function aiAnswersText(answers: AiQuestionAnswer[]): string {
  return answers.map(item => item.question.question.trim() + ' ' + item.answer.trim()).join('\n');
}

export function aiAnswersPrompt(answers: AiQuestionAnswer[]): {message: string; secrets?: Record<string, string>} {
  const secrets: Record<string, string> = {};
  const lines = answers.map((item, index) => {
    if (!item.secret || !item.answer) {
      return item.question.question.trim() + ' ' + item.answer.trim();
    }
    const name = (item.question.id || '').replace(/[^A-Za-z0-9_.-]/g, '_').slice(0, 64) || 'answer_' + (index + 1);
    secrets[name] = item.answer;
    return item.question.question.trim() + ' {{secret:' + name + '}}';
  });
  return Object.keys(secrets).length ? {message: lines.join('\n'), secrets} : {message: lines.join('\n')};
}

export function aiAnswersOf(content: string | undefined, questions: AiQuestion[] | undefined): AiQuestionAnswer[] | null {
  if (!content || !questions?.length) {
    return null;
  }
  const lines = content.split('\n').map(line => line.trim()).filter(Boolean);
  const answers: AiQuestionAnswer[] = [];
  for (const line of lines) {
    const found = questions.map(question => ({question, asked: askedPrefix(question).exec(line)})).find(item => !!item.asked);
    if (!found) {
      return null;
    }
    answers.push({question: found.question, answer: line.slice(found.asked[0].length).trim()});
  }
  return answers.length ? answers : null;
}

function askedPrefix(question: AiQuestion): RegExp {
  const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const asked = question.parts?.length
    ? question.parts.map(part => part.severity ? '.+?' : escape(part.text ?? '')).join('')
    : escape(question.question.trim());
  return new RegExp('^' + asked.trim() + ' ');
}

function recommendedOf(question: AiQuestion): string[] {
  const recommended = Array.isArray(question.recommended) ? question.recommended : question.recommended ? [question.recommended] : [];
  return recommended.filter(label => question.options.some(option => option.label === label));
}

@Component({
  selector: 'tb-ai-question',
  templateUrl: './ai-question.component.html',
  changeDetection: ChangeDetectionStrategy.OnPush,
  standalone: false
})
export class AiQuestionComponent {

  questions = input.required<AiQuestion[]>();
  answered = input<AiQuestionAnswer[] | null>(null);
  disabled = input(false);
  time = input<number | undefined>(undefined);

  @Output() done = new EventEmitter<AiQuestionAnswer[]>();
  @Output() skip = new EventEmitter<AiQuestionAnswer[]>();

  private translate = inject(TranslateService);
  private popoverService = inject(TbPopoverService);
  private renderer = inject(Renderer2);
  private viewContainerRef = inject(ViewContainerRef);

  colorOf = aiColorOf;
  isFree = aiIsFree;

  at = signal(0);
  move = signal<'next' | 'back' | null>(null);
  dayOpen = signal<string | null>(null);
  private picked = signal<Record<string, string>>({});
  private days: Record<string, AiPickedDay> = {};
  private chosen = signal<Record<string, string[]>>({});
  private typed = signal<Record<string, string>>({});

  current = computed(() => this.questions()[Math.min(this.at(), this.questions().length - 1)]);
  last = computed(() => this.at() >= this.questions().length - 1);

  valueOf(question: AiQuestion): string {
    const picked = this.picked()[question.id];
    if (picked !== undefined) {
      return picked;
    }
    return this.isFree(question) || question.date ? '' : this.defaultOf(question);
  }

  kind(question: AiQuestion): AiQuestionKind {
    return aiKindOf(question);
  }

  isChosen(question: AiQuestion, label: string): boolean {
    return (this.chosen()[question.id] ?? recommendedOf(question)).includes(label);
  }

  toggle(question: AiQuestion, label: string): void {
    const current = this.chosen()[question.id] ?? recommendedOf(question);
    this.chosen.update(values => ({...values, [question.id]: current.includes(label) ? current.filter(item => item !== label) : [...current, label]}));
  }

  isOther(question: AiQuestion): boolean {
    if (this.isFree(question)) {
      return true;
    }
    if (question.multiple) {
      return !!this.otherText(question).trim();
    }
    return this.picked()[question.id] === null;
  }

  otherText(question: AiQuestion): string {
    const typed = this.typed()[question.id];
    if (typed !== undefined) {
      return typed;
    }
    const suggested = aiIsNumber(question) ? question.number?.suggested : undefined;
    return suggested !== undefined && suggested !== null ? aiSayNumber(suggested, this.locale()) : '';
  }

  otherLabel(question: AiQuestion): string {
    return question.other?.label || this.translate.instant(this.isFree(question) ? 'ai-assistant.question.your-answer'
      : question.date ? 'ai-assistant.question.another-day' : 'ai-assistant.question.other');
  }

  colorValue(question: AiQuestion): string {
    const picked = this.picked()[question.id];
    return picked === null || aiIsFree(question) ? this.typed()[question.id] ?? '' : picked ?? this.defaultOf(question);
  }

  setColor(question: AiQuestion, value: string): void {
    if (question.options.some(option => option.label === value)) {
      this.pick(question, value);
    } else {
      this.picked.update(values => ({...values, [question.id]: null}));
      this.typed.update(values => ({...values, [question.id]: value}));
    }
  }

  setTyped(question: AiQuestion, value: string): void {
    this.pickOther(question);
    this.typed.update(values => ({...values, [question.id]: value}));
  }

  openDay(question: AiQuestion, chip: HTMLElement): void {
    if (this.disabled()) {
      return;
    }
    if (this.popoverService.hasPopover(chip)) {
      this.popoverService.hidePopover(chip);
      return;
    }
    const today = new Date();
    const chosen = this.days[question.id];
    const popover = this.popoverService.displayPopover({
      trigger: chip,
      renderer: this.renderer,
      hostView: this.viewContainerRef,
      componentType: AiDatePanelComponent,
      preferredPlacement: ['bottomLeft', 'bottom', 'topLeft', 'top'],
      context: {
        selected: chosen?.date ?? new Date(today.getFullYear(), today.getMonth(), today.getDate() + 1),
        time: chosen?.time ?? '9:00'
      },
      showCloseButton: false,
      popoverContentStyle: {padding: '8px 12px 12px'},
      isModal: true
    });
    this.dayOpen.set(question.id);
    popover.tbHideStart.subscribe(() => {
      this.dayOpen.set(null);
      if (popover.tbComponentRef?.instance.hasFocus() || document.activeElement === document.body) {
        chip.focus();
      }
    });
    popover.tbComponentRef.instance.popover = popover;
    popover.tbComponentRef.instance.applied.subscribe((day: AiPickedDay) => {
      this.days[question.id] = day;
      this.picked.update(values => ({...values, [question.id]: null}));
      this.typed.update(values => ({...values, [question.id]:
        `${day.date.toLocaleDateString(this.locale(), {weekday: 'long', day: 'numeric', month: 'short'})}, ${day.time}`}));
      popover.hide();
    });
  }

  private locale(): string {
    return aiLocale(this.translate.currentLang);
  }

  ready(question: AiQuestion): boolean {
    if (question.multiple && !this.isFree(question)) {
      return true;
    }
    if (aiKindOf(question) === 'color') {
      return aiColorReady(question, this.colorValue(question));
    }
    if (this.isOther(question) && aiIsNumber(question)) {
      return aiNumberReady(this.otherText(question), this.locale());
    }
    return this.isOther(question) ? !!this.otherText(question).trim() : !!this.valueOf(question);
  }

  sheet = computed(() => this.questions().length > 1 && this.questions().every(question =>
    !question.multiple && !aiIsFree(question) && (aiKindOf(question) === 'chips' || aiKindOf(question) === 'color' || question.options.length <= 3)));

  allReady = computed(() => this.questions().every(question => this.ready(question)));

  finish(): void {
    if (!this.disabled() && this.questions().every(question => this.ready(question))) {
      this.done.emit(this.answers());
    }
  }

  chosenHint(question: AiQuestion): string | undefined {
    const value = this.valueOf(question);
    return question.options.find(option => option.label === value)?.hint;
  }

  pick(question: AiQuestion, label: string): void {
    this.picked.update(values => ({...values, [question.id]: label}));
  }

  pickOther(question: AiQuestion): void {
    if (question.multiple || this.isFree(question)) {
      return;
    }
    if (!this.isOther(question)) {
      this.picked.update(values => ({...values, [question.id]: null}));
    }
  }

  type(question: AiQuestion, area: HTMLTextAreaElement | HTMLInputElement): void {
    this.pickOther(question);
    this.typed.update(values => ({...values, [question.id]: area.value}));
    if (area instanceof HTMLTextAreaElement) {
      area.style.height = 'auto';
      area.style.height = area.scrollHeight + 'px';
    }
  }

  shown(item: {question: AiQuestion; answer: string}): string {
    return item.question.secret && item.answer && item.answer !== this.translate.instant('ai-assistant.question.no-answer') ? '••••••••' : item.answer;
  }

  next(): void {
    const question = this.current();
    if (!question || !this.ready(question) || this.disabled()) {
      return;
    }
    if (this.last()) {
      this.done.emit(this.answers());
    } else {
      this.move.set('next');
      this.at.update(index => index + 1);
    }
  }

  back(): void {
    this.move.set('back');
    this.at.update(index => Math.max(0, index - 1));
  }

  skipAll(): void {
    if (!this.disabled()) {
      this.skip.emit(this.questions().map(question => this.given(question)
        ? {question, answer: this.answerOf(question), secret: !!question.secret && !question.options?.length}
        : {question, answer: this.defaultOf(question)}));
    }
  }

  onEnter(event: Event): void {
    const keyboard = event as KeyboardEvent;
    if (!keyboard.shiftKey && !keyboard.isComposing) {
      event.preventDefault();
      if (this.sheet()) {
        this.finish();
      } else {
        this.next();
      }
    }
  }

  private given(question: AiQuestion): boolean {
    return question.multiple && !this.isFree(question)
      ? this.answerOf(question) !== this.translate.instant('ai-assistant.question.none')
      : this.ready(question);
  }

  private answers(): AiQuestionAnswer[] {
    return this.questions().map(question => ({question, answer: this.answerOf(question), secret: !!question.secret && !question.options?.length}));
  }

  private answerOf(question: AiQuestion): string {
    if (question.multiple && !this.isFree(question)) {
      const values = [...question.options.map(option => option.label).filter(label => this.isChosen(question, label))];
      const typed = this.otherText(question).trim();
      if (typed) {
        values.push(typed);
      }
      return values.length ? values.join(MULTI_SEPARATOR) : this.translate.instant('ai-assistant.question.none');
    }
    if (aiKindOf(question) === 'color') {
      return aiColorAnswer(question, this.colorValue(question));
    }
    if (this.isOther(question) && aiIsNumber(question)) {
      const value = this.otherText(question).trim();
      return value && question.number?.unit ? `${value} ${question.number.unit}` : value;
    }
    return this.isOther(question) ? this.otherText(question).trim() : this.valueOf(question);
  }

  private defaultOf(question: AiQuestion): string {
    if (this.isFree(question)) {
      return this.translate.instant('ai-assistant.question.no-answer');
    }
    if (question.multiple) {
      const recommended = recommendedOf(question);
      return recommended.length ? recommended.join(MULTI_SEPARATOR) : this.translate.instant('ai-assistant.question.none');
    }
    return recommendedOf(question)[0] ?? question.options?.[0]?.label ?? '';
  }
}
