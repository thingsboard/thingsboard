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

const CHAT_NAME_MAX = 44;
const CHAT_NAME_MIN_CUT = 20;

export function aiChatNameOf(prompt: string): string {
  const first = prompt.replace(/[*`#>]|(?<![^\s])_+|_+(?![^\s])/g, '').trim().split(/[.!?](?:\s|$)|:\s|\n/)[0].trim();
  if (first.length <= CHAT_NAME_MAX) {
    return first;
  }
  const space = first.lastIndexOf(' ', CHAT_NAME_MAX);
  return first.slice(0, space > CHAT_NAME_MIN_CUT ? space : CHAT_NAME_MAX).replace(/[,;·\s]+$/, '') + '…';
}
