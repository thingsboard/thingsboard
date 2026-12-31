// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { WritableSignal } from '@angular/core';
import { Observable } from 'rxjs';
import { AnswerRatingEvent, AnswerReportEvent } from '@home/components/ai/ai-chat-messages.component';
import { AnswerFeedback, AnswerRating } from '@shared/models/ai-chat.models';

const END_IN_VIEW = 160;

export interface AiLogScrollState {
  scrolled: WritableSignal<boolean>;
  atEnd: WritableSignal<boolean>;
  newTurns: WritableSignal<number>;
}

export function aiTrackLogScroll(area: HTMLElement, state: AiLogScrollState, reachedEnd: () => void): void {
  const scrolled = area.scrollTop > 0;
  if (scrolled !== state.scrolled()) {
    state.scrolled.set(scrolled);
  }
  const atEnd = area.scrollHeight - area.scrollTop - area.clientHeight < END_IN_VIEW;
  if (atEnd !== state.atEnd()) {
    state.atEnd.set(atEnd);
  }
  if (atEnd) {
    state.newTurns.set(0);
    reachedEnd();
  }
}

export interface AiAnswerFeedback {
  patch: (patch: {rating?: Exclude<AnswerRating, 'NONE'>; reported?: boolean}) => void;
  send: (feedback: Omit<AnswerFeedback, 'answer'>) => Observable<void>;
  failed: () => void;
}

export function aiRateAnswer(event: AnswerRatingEvent, before: Exclude<AnswerRating, 'NONE'> | undefined, feedback: AiAnswerFeedback): void {
  feedback.patch({rating: event.rating === 'NONE' ? undefined : event.rating});
  feedback.send({rating: event.rating}).subscribe({
    error: () => {
      feedback.patch({rating: before});
      feedback.failed();
    }
  });
}

export function aiReportAnswer(event: AnswerReportEvent, feedback: AiAnswerFeedback, reported: () => void): void {
  feedback.patch({reported: true});
  feedback.send({problem: event.problem, comment: event.comment}).subscribe({
    next: () => reported(),
    error: () => {
      feedback.patch({reported: false});
      feedback.failed();
    }
  });
}
