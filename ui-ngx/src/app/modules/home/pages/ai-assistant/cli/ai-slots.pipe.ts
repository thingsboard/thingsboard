// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, Pipe, PipeTransform } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';

export interface AiSlotPart {
  text?: string;
  slot?: string;
}

export function aiSlotParts(text: string): AiSlotPart[] {
  const parts: AiSlotPart[] = [];
  const pattern = /\{\{\s*([\w-]+)\s*\}\}/g;
  let last = 0;
  for (const match of text.matchAll(pattern)) {
    if (match.index > last) {
      parts.push({text: text.slice(last, match.index)});
    }
    parts.push({slot: match[1]});
    last = match.index + match[0].length;
  }
  if (last < text.length) {
    parts.push({text: text.slice(last)});
  }
  return parts;
}

@Pipe({
  name: 'tbAiSlots',
  pure: false,
  standalone: false
})
export class AiSlotsPipe implements PipeTransform {

  private translate = inject(TranslateService);
  private cacheKey: string;
  private cached: AiSlotPart[] = [];

  transform(key: string): AiSlotPart[] {
    const text: string = this.translate.instant(key);
    const cacheKey = key + '\u0000' + text;
    if (cacheKey !== this.cacheKey) {
      this.cacheKey = cacheKey;
      this.cached = aiSlotParts(text);
    }
    return this.cached;
  }
}
