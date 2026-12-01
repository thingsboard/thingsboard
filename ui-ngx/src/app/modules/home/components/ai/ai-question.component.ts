// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, computed, ElementRef, EventEmitter, HostListener, inject, input, Output, Renderer2, signal, ViewChild, ViewContainerRef } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { AiQuestion, AiQuestionAnswer } from '@shared/models/solution-creator.models';
import { TbPopoverService } from '@shared/components/popover.service';
import { ColorPickerPanelComponent } from '@shared/components/color-picker/color-picker-panel.component';
import tinycolor from 'tinycolor2';

const MULTI_SEPARATOR = ', ';

const HEX_COLOR = /#[0-9a-f]{6}(?![0-9a-z])|#[0-9a-f]{3}(?![0-9a-z])/i;

export function aiColorOf(text: string | undefined): string | null {
  return text?.match(HEX_COLOR)?.[0] ?? null;
}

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
    const question = questions.find(item => line.startsWith(item.question.trim() + ' '));
    if (!question) {
      return null;
    }
    answers.push({question, answer: line.slice(question.question.trim().length).trim()});
  }
  return answers.length ? answers : null;
}

interface AiCalendarState {
  id: string;
  y: number;
  m: number;
  sel: number;
  time: string;
  error: boolean;
  up: boolean;
  shift: number;
}

interface AiCalendarDay {
  date: Date;
  time: number;
  day: number;
  past: boolean;
  today: boolean;
  selected: boolean;
  label: string;
}

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}

function sayNumber(value: number): string {
  return String(value).replace('-', '\u2212');
}

function readNumber(text: string): number {
  return parseFloat(String(text).replace(/[,\s]/g, '').replace('\u2212', '-'));
}

function readTime(text: string): string | null {
  const match = String(text).trim().match(/^(\d{1,2})(?:[:.h]?(\d{2}))?$/);
  if (!match) {
    return null;
  }
  const hours = +match[1];
  const minutes = match[2] ? +match[2] : 0;
  return hours < 24 && minutes < 60 ? `${hours}:${String(minutes).padStart(2, '0')}` : null;
}

function recommendedOf(question: AiQuestion): string[] {
  const recommended = Array.isArray(question.recommended) ? question.recommended : question.recommended ? [question.recommended] : [];
  return recommended.filter(label => question.options.some(option => option.label === label));
}

@Component({
  selector: 'tb-ai-question',
  templateUrl: './ai-question.component.html',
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
  private elementRef: ElementRef<HTMLElement> = inject(ElementRef);
  private popoverService = inject(TbPopoverService);
  private renderer = inject(Renderer2);
  private viewContainerRef = inject(ViewContainerRef);

  colorOf = aiColorOf;

  at = signal(0);
  move = signal<'next' | 'back' | null>(null);
  private picked = signal<Record<string, string>>({});
  shownSecret = signal<string | null>(null);
  hexWrong = signal<Record<string, boolean>>({});
  calendar = signal<AiCalendarState | null>(null);
  @ViewChild('calPop') calPop?: ElementRef<HTMLElement>;
  private calTrigger: HTMLElement | null = null;
  private days: Record<string, {date: number; time: string}> = {};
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

  isFree(question: AiQuestion): boolean {
    return !question.options?.length;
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
    const suggested = this.isNumber(question) ? question.number?.suggested : undefined;
    return suggested !== undefined && suggested !== null ? sayNumber(suggested) : '';
  }

  otherLabel(question: AiQuestion): string {
    return question.other?.label || this.translate.instant(this.isFree(question) ? 'ai-assistant.question.your-answer'
      : question.date ? 'ai-assistant.question.another-day' : 'ai-assistant.question.other');
  }

  isNumber(question: AiQuestion): boolean {
    return !!question.number && !question.multiple && !question.secret && !question.date && !this.isColor(question);
  }

  numSize(question: AiQuestion): 's' | 'm' | 'l' {
    return question.number?.size === 'short' ? 's' : question.number?.size === 'medium' ? 'm' : 'l';
  }

  stepOf(question: AiQuestion): number {
    return question.number?.step && question.number.step > 0 ? question.number.step : 1;
  }

  stepNumber(question: AiQuestion, input: HTMLInputElement, direction: number): void {
    if (this.disabled()) {
      return;
    }
    const current = readNumber(input.value);
    const base = isNaN(current) ? (question.number?.suggested ?? 0) : current;
    input.value = sayNumber(Math.round((base + direction * this.stepOf(question)) * 100) / 100);
    this.type(question, input);
    input.focus();
  }

  toggleSecret(question: AiQuestion, input: HTMLInputElement): void {
    this.shownSecret.update(id => id === question.id ? null : question.id);
    input.focus();
  }

  toggleCalendar(question: AiQuestion, chip: HTMLElement): void {
    if (this.disabled()) {
      return;
    }
    if (this.calendar()?.id === question.id) {
      this.closeCalendar(false);
      return;
    }
    const today = startOfDay(new Date());
    const chosen = this.days[question.id];
    const day = chosen ? new Date(chosen.date) : new Date(today.getFullYear(), today.getMonth(), today.getDate() + 1);
    this.calTrigger = chip;
    this.calendar.set({id: question.id, y: day.getFullYear(), m: day.getMonth(), sel: day.getTime(), time: chosen?.time ?? '9:00', error: false, up: false, shift: 0});
    setTimeout(() => {
      this.placeCalendar();
      this.focusDay();
    });
  }

  closeCalendar(back: boolean): void {
    this.calendar.set(null);
    if (back) {
      this.calTrigger?.focus();
    }
  }

  canGoBack(): boolean {
    const cal = this.calendar();
    const today = new Date();
    return !!cal && (cal.y > today.getFullYear() || (cal.y === today.getFullYear() && cal.m > today.getMonth()));
  }

  shiftMonth(by: number): void {
    this.calendar.update(cal => {
      if (!cal) {
        return cal;
      }
      const first = new Date(cal.y, cal.m + by, 1);
      return {...cal, y: first.getFullYear(), m: first.getMonth()};
    });
  }

  monthTitle(): string {
    const cal = this.calendar();
    return cal ? new Date(cal.y, cal.m, 1).toLocaleDateString(this.locale(), {month: 'long', year: 'numeric'}) : '';
  }

  weekdays(): string[] {
    return Array.from({length: 7}, (_, index) => new Date(2024, 0, 1 + index).toLocaleDateString(this.locale(), {weekday: 'short'}).slice(0, 2));
  }

  leadDays(): number[] {
    const cal = this.calendar();
    return cal ? Array.from({length: (new Date(cal.y, cal.m, 1).getDay() + 6) % 7}, (_, index) => index) : [];
  }

  monthDays(): AiCalendarDay[] {
    const cal = this.calendar();
    if (!cal) {
      return [];
    }
    const today = startOfDay(new Date()).getTime();
    const count = new Date(cal.y, cal.m + 1, 0).getDate();
    return Array.from({length: count}, (_, index) => {
      const date = new Date(cal.y, cal.m, index + 1);
      const time = date.getTime();
      const label = date.toLocaleDateString(this.locale(), {weekday: 'long', day: 'numeric', month: 'long'});
      return {date, time, day: index + 1, past: time < today, today: time === today, selected: time === cal.sel,
        label: time === today ? this.translate.instant('ai-assistant.question.today', {day: label}) : label};
    });
  }

  selectDay(date: Date): void {
    this.calendar.update(cal => cal ? {...cal, sel: date.getTime()} : cal);
    setTimeout(() => this.focusDay());
  }

  calendarKey(event: KeyboardEvent): void {
    const cal = this.calendar();
    if (!cal || !(event.target as HTMLElement).classList.contains('k-cal-d')) {
      return;
    }
    const weekday = (new Date(cal.sel).getDay() + 6) % 7;
    const by = {ArrowLeft: -1, ArrowRight: 1, ArrowUp: -7, ArrowDown: 7, Home: -weekday, End: 6 - weekday}[event.key];
    if (by === undefined) {
      return;
    }
    event.preventDefault();
    const current = new Date(cal.sel);
    const next = new Date(current.getFullYear(), current.getMonth(), current.getDate() + by);
    if (next.getTime() < startOfDay(new Date()).getTime()) {
      return;
    }
    this.calendar.set({...cal, sel: next.getTime(), y: next.getFullYear(), m: next.getMonth()});
    setTimeout(() => this.focusDay());
  }

  typeTime(value: string): void {
    this.calendar.update(cal => cal ? {...cal, time: value, error: false} : cal);
  }

  settleTime(input: HTMLInputElement): void {
    const time = readTime(input.value);
    if (time) {
      input.value = time;
      this.typeTime(time);
    }
  }

  stepTime(input: HTMLInputElement, minutes: number): void {
    const time = readTime(input.value);
    if (!time) {
      return;
    }
    const [hours, mins] = time.split(':').map(Number);
    const total = (((hours * 60 + mins + minutes) % 1440) + 1440) % 1440;
    input.value = `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`;
    this.typeTime(input.value);
  }

  applyDay(question: AiQuestion, input: HTMLInputElement): void {
    const cal = this.calendar();
    if (!cal) {
      return;
    }
    const time = readTime(input.value);
    if (!time) {
      this.calendar.set({...cal, error: true});
      input.focus();
      return;
    }
    const day = new Date(cal.sel);
    this.days[question.id] = {date: cal.sel, time};
    this.picked.update(values => ({...values, [question.id]: null}));
    this.typed.update(values => ({...values, [question.id]:
      `${day.toLocaleDateString(this.locale(), {weekday: 'long', day: 'numeric', month: 'short'})}, ${time}`}));
    this.closeCalendar(true);
  }

  @HostListener('document:mousedown', ['$event'])
  onDocumentDown(event: MouseEvent): void {
    if (!this.calendar()) {
      return;
    }
    const target = event.target as Node;
    if (!this.calPop?.nativeElement.contains(target) && !this.calTrigger?.contains(target)) {
      this.closeCalendar(false);
    }
  }

  private placeCalendar(): void {
    const pop = this.calPop?.nativeElement;
    const cal = this.calendar();
    if (!pop || !cal) {
      return;
    }
    const box = pop.getBoundingClientRect();
    let top = 0;
    let bottom = innerHeight;
    let left = 0;
    let right = innerWidth;
    for (let element = pop.parentElement; element && element !== document.body; element = element.parentElement) {
      const style = getComputedStyle(element);
      if (/(auto|scroll|hidden|clip)/.test(style.overflowY + style.overflowX)) {
        const rect = element.getBoundingClientRect();
        top = Math.max(top, rect.top);
        bottom = Math.min(bottom, rect.bottom);
        left = Math.max(left, rect.left);
        right = Math.min(right, rect.right);
      }
    }
    const anchor = pop.parentElement.getBoundingClientRect();
    const up = box.bottom > bottom - 8 && anchor.top - top - 6 >= box.height;
    const over = box.right - (right - 8);
    const shift = over > 0 ? -Math.min(over, Math.max(0, box.left - left - 8)) : 0;
    this.calendar.set({...cal, up, shift});
  }

  private focusDay(): void {
    const pop = this.calPop?.nativeElement;
    (pop?.querySelector('.k-cal-d[aria-pressed="true"]') as HTMLElement ?? pop?.querySelector('.k-cal-d:not([disabled])') as HTMLElement)?.focus({preventScroll: true});
  }

  private locale(): string {
    return (this.translate.currentLang || 'en_US').replace('_', '-');
  }

  ready(question: AiQuestion): boolean {
    if (question.multiple && !this.isFree(question)) {
      return true;
    }
    if (this.isOther(question) && this.isColor(question)) {
      return !!this.hexOf(this.otherText(question));
    }
    return this.isOther(question) ? !!this.otherText(question).trim() : !!this.valueOf(question);
  }

  sheet = computed(() => this.questions().length > 1 && this.questions().every(question =>
    !question.multiple && !this.isFree(question) && (this.isChipRow(question) || question.options.length <= 3)));

  allReady = computed(() => this.questions().every(question => this.ready(question)));

  finish(): void {
    if (!this.disabled() && this.questions().every(question => this.ready(question))) {
      this.done.emit(this.answers());
    }
  }

  isChipRow(question: AiQuestion): boolean {
    return !question.multiple && question.options.length >= 2 && question.options.length <= (this.isColor(question) ? 6 : 4)
      && question.options.every(option => option.label.length <= 24);
  }

  chosenHint(question: AiQuestion): string | undefined {
    const value = this.valueOf(question);
    return question.options.find(option => option.label === value)?.hint;
  }

  pick(question: AiQuestion, label: string): void {
    this.picked.update(values => ({...values, [question.id]: label}));
  }

  isColor(question: AiQuestion): boolean {
    return !question.multiple && !question.secret
      && (!!question.color || (!!question.options?.length && question.options.every(option => !!aiColorOf(option.label))));
  }

  hexOf(text: string | undefined): string | null {
    const digits = (text ?? '').trim().replace(/^#/, '');
    if (!/^([0-9a-f]{3}|[0-9a-f]{6})$/i.test(digits)) {
      return null;
    }
    const full = digits.length === 3 ? digits.split('').map(digit => digit + digit).join('') : digits;
    return '#' + full.toUpperCase();
  }

  hexDigits(question: AiQuestion): string {
    return this.otherText(question).replace(/^#/, '');
  }

  openHex(question: AiQuestion, field: HTMLInputElement | undefined): void {
    if (this.disabled()) {
      return;
    }
    if (!this.isOther(question)) {
      this.picked.update(values => ({...values, [question.id]: null}));
    }
    setTimeout(() => (field ?? this.elementRef.nativeElement.querySelector<HTMLInputElement>('.k-hex-in'))?.focus());
  }

  typeHex(question: AiQuestion, field: HTMLInputElement): void {
    if (field.value.startsWith('#')) {
      field.value = field.value.slice(1);
    }
    this.pickOther(question);
    this.typed.update(values => ({...values, [question.id]: field.value.trim()}));
    if (this.hexOf(field.value)) {
      this.hexWrong.update(values => ({...values, [question.id]: false}));
    }
  }

  checkHex(question: AiQuestion, field: HTMLInputElement): void {
    this.hexWrong.update(values => ({...values, [question.id]: !!field.value.trim() && !this.hexOf(field.value)}));
  }

  hexEnter(question: AiQuestion, event: Event, field: HTMLInputElement): void {
    if ((event as KeyboardEvent).isComposing) {
      return;
    }
    event.preventDefault();
    if (this.hexOf(field.value)) {
      this.onEnter(event);
    } else {
      this.hexWrong.update(values => ({...values, [question.id]: true}));
    }
  }

  openColorPicker(question: AiQuestion, trigger: HTMLElement, field: HTMLInputElement): void {
    if (this.disabled()) {
      return;
    }
    if (this.popoverService.hasPopover(trigger)) {
      this.popoverService.hidePopover(trigger);
      return;
    }
    const popover = this.popoverService.displayPopover({
      trigger,
      renderer: this.renderer,
      hostView: this.viewContainerRef,
      componentType: ColorPickerPanelComponent,
      preferredPlacement: ['bottomLeft', 'bottom', 'topLeft', 'top'],
      context: {color: this.hexOf(this.otherText(question)) ?? '#305680', disableAlpha: true, colorCancelButton: true},
      showCloseButton: false,
      popoverContentStyle: {padding: '12px 4px 12px 12px'},
      isModal: true
    });
    popover.tbComponentRef.instance.popover = popover;
    popover.tbComponentRef.instance.colorSelected.subscribe((color: string) => {
      popover.hide();
      field.value = tinycolor(color).toHex().toUpperCase();
      this.typeHex(question, field);
    });
    popover.tbComponentRef.instance.colorCancelDialog.subscribe(() => popover.hide());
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
    if (this.isOther(question) && this.isNumber(question)) {
      const value = this.otherText(question).trim();
      return value && question.number?.unit ? `${value} ${question.number.unit}` : value;
    }
    if (this.isOther(question) && this.isColor(question)) {
      return this.hexOf(this.otherText(question)) ?? '';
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
