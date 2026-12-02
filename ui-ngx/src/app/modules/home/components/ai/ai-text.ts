// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1

export const MINUS = '\u2212';

export const SEVERITY_MARK = /\{(CRITICAL|MAJOR|MINOR|WARNING|INDETERMINATE)\}/;

export function aiTrueMinus(text: string): string {
  return text.replace(/(^|[\s(=:])-(?=\d)/g, '$1' + MINUS);
}

export function aiLocale(lang: string | undefined): string | undefined {
  return lang ? lang.replace('_', '-') : undefined;
}

export function aiClockText(time: number | undefined, lang: string | undefined): string {
  return new Date(time ?? Date.now()).toLocaleTimeString(aiLocale(lang), {hour: '2-digit', minute: '2-digit', hourCycle: 'h23'});
}
