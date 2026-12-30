// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable, inject, signal } from '@angular/core';
import { AiChatsService } from '@core/services/ai-chats.service';
import { aiServiceUnreachable } from '@home/components/ai/ai-toast.models';

@Injectable({providedIn: 'root'})
export class AiServiceStatusService {

  private static readonly RETRY_MS = 5000;

  private readonly chats = inject(AiChatsService);

  private readonly downState = signal(false);

  readonly down = this.downState.asReadonly();

  private retry: ReturnType<typeof setInterval> | undefined;

  private probing = false;

  report(error: unknown): boolean {
    if (!aiServiceUnreachable(error)) {
      return false;
    }
    if (!this.downState()) {
      this.downState.set(true);
      this.retry = setInterval(() => this.probe(), AiServiceStatusService.RETRY_MS);
    }
    return true;
  }

  private probe(): void {
    if (document.hidden || this.probing) {
      return;
    }
    this.probing = true;
    this.chats.refresh().subscribe({
      next: () => this.back(),
      error: error => {
        this.probing = false;
        if (!aiServiceUnreachable(error)) {
          this.back();
        }
      }
    });
  }

  private back(): void {
    this.probing = false;
    clearInterval(this.retry);
    this.retry = undefined;
    this.downState.set(false);
  }
}
