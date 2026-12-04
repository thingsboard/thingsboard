// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, Injectable } from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';

const KEPT_KEY = 'tb_home_load_kept';
const READ_KEY = 'tb_home_load_read';
const READ_EVERY_MS = 60_000;

interface Kept {
  h: Record<string, number>;
  at: Record<string, number>;
}

/**
 * What Home keeps between visits, per user: each card's height at its width, so a skeleton takes the room the card had and
 * the read lands without moving the page; when each card was last read, for the foot of a failed refresh; and the last read
 * itself for the cards that show it at once (the person's own and slow-changing things).
 */
@Injectable({
  providedIn: 'root'
})
export class HomeLoadService {

  private store = inject(Store<AppState>);
  private kept: Kept = this.readKept();
  private persistTimer: ReturnType<typeof setTimeout> | null = null;

  height(card: string, width: number): number | null {
    return this.kept.h[this.heightKey(card, width)] ?? null;
  }

  keepHeight(card: string, width: number, height: number): void {
    const key = this.heightKey(card, width);
    if (height > 0 && this.kept.h[key] !== height) {
      this.kept.h[key] = height;
      this.persist();
    }
  }

  readAt(card: string): number | null {
    return this.kept.at[this.cardKey(card)] ?? null;
  }

  markRead(card: string): void {
    const key = this.cardKey(card);
    const now = Date.now();
    if (!this.kept.at[key] || now - this.kept.at[key] > READ_EVERY_MS) {
      this.kept.at[key] = now;
      this.persist();
    }
  }

  lastRead<T>(card: string): T | null {
    try {
      const value = localStorage.getItem(`${READ_KEY}_${this.cardKey(card)}`);
      return value ? JSON.parse(value) as T : null;
    } catch {
      return null;
    }
  }

  keepRead<T>(card: string, data: T): void {
    try {
      localStorage.setItem(`${READ_KEY}_${this.cardKey(card)}`, JSON.stringify(data));
    } catch {
      return;
    }
    this.markRead(card);
  }

  private cardKey(card: string): string {
    return `${getCurrentAuthUser(this.store)?.userId ?? ''}|${card}`;
  }

  private heightKey(card: string, width: number): string {
    return `${this.cardKey(card)}|${Math.round(width / 24)}`;
  }

  private readKept(): Kept {
    try {
      const kept = JSON.parse(localStorage.getItem(KEPT_KEY) || '{}') || {};
      return {h: kept.h || {}, at: kept.at || {}};
    } catch {
      return {h: {}, at: {}};
    }
  }

  private persist(): void {
    if (this.persistTimer) {
      clearTimeout(this.persistTimer);
    }
    this.persistTimer = setTimeout(() => {
      this.persistTimer = null;
      try {
        localStorage.setItem(KEPT_KEY, JSON.stringify(this.kept));
      } catch {
        return;
      }
    }, 200);
  }
}
