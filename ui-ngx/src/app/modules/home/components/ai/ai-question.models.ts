// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { AiQuestion, AiQuestionKind } from '@shared/models/solution-creator.models';
import { MINUS } from '@home/components/ai/ai-text';

export { aiLocale } from '@home/components/ai/ai-text';

const HEX_COLOR = /#[0-9a-f]{6}(?![0-9a-z])|#[0-9a-f]{3}(?![0-9a-z])/i;


export function aiColorOf(text: string | undefined): string | null {
  return text?.match(HEX_COLOR)?.[0] ?? null;
}

export function aiIsFree(question: AiQuestion): boolean {
  return !question.options?.length;
}

export function aiIsColor(question: AiQuestion): boolean {
  return !question.multiple && !question.secret
    && (!!question.color || (!!question.options?.length && question.options.every(option => !!aiColorOf(option.label))));
}

export function aiIsNumber(question: AiQuestion): boolean {
  return !!question.number && !question.multiple && !question.secret && !question.date && !aiIsColor(question);
}

export function aiIsChipRow(question: AiQuestion): boolean {
  return !question.multiple && question.options.length >= 2 && question.options.length <= (aiIsColor(question) ? 6 : 4)
    && question.options.every(option => option.label.length <= 24);
}

export function aiQuestionKind(question: AiQuestion): AiQuestionKind {
  const free = aiIsFree(question);
  if (aiIsColor(question)) {
    return 'color';
  }
  if (free) {
    return question.secret ? 'secret' : aiIsNumber(question) ? 'number' : 'text';
  }
  if (question.multiple) {
    return 'multi';
  }
  if (question.date) {
    return 'date';
  }
  return aiIsChipRow(question) ? 'chips' : 'cards';
}

export function aiKindOf(question: AiQuestion): AiQuestionKind {
  return question.kind ?? aiQuestionKind(question);
}

function commaDecimal(locale?: string): boolean {
  return (1.5).toLocaleString(locale).charAt(1) === ',';
}

export function aiSayNumber(value: number, locale?: string): string {
  const text = String(value).replace('-', MINUS);
  return commaDecimal(locale) ? text.replace('.', ',') : text;
}

export function aiReadNumber(text: string, locale?: string): number {
  let normalized = String(text ?? '').trim().replace(/[\s\u00a0\u202f']/g, '').replace(MINUS, '-');
  if (commaDecimal(locale)) {
    const grouped = normalized.includes(',') || /^-?\d{1,3}(\.\d{3})+$/.test(normalized);
    normalized = (grouped ? normalized.replace(/\./g, '') : normalized).replace(',', '.');
  } else {
    const thousands = /^-?\d{1,3}(,\d{3})+(\.\d+)?$/.test(normalized);
    normalized = normalized.includes(',') && !normalized.includes('.') && !thousands ? normalized.replace(',', '.') : normalized.replace(/,/g, '');
  }
  return /^[-+]?(\d+\.?\d*|\.\d+)$/.test(normalized) ? parseFloat(normalized) : NaN;
}

export function aiNumberReady(text: string, locale?: string): boolean {
  return !isNaN(aiReadNumber(text, locale));
}

export function aiStepDecimals(step: number): number {
  const text = String(step);
  return text.includes('e-') ? +text.split('e-')[1] : (text.split('.')[1]?.length ?? 0);
}

export function aiHexOf(text: string | undefined): string | null {
  const digits = (text ?? '').trim().replace(/^#/, '');
  if (!/^([0-9a-f]{3}|[0-9a-f]{6})$/i.test(digits)) {
    return null;
  }
  const full = digits.length === 3 ? digits.split('').map(digit => digit + digit).join('') : digits;
  return '#' + full.toUpperCase();
}

export function aiReadTime(text: string): string | null {
  const match = String(text).trim().match(/^(\d{1,2})(?:[:.h]?(\d{2}))?$/);
  if (!match) {
    return null;
  }
  const hours = +match[1];
  const minutes = match[2] ? +match[2] : 0;
  return hours < 24 && minutes < 60 ? `${hours}:${String(minutes).padStart(2, '0')}` : null;
}

