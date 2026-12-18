// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { HttpErrorResponse } from '@angular/common/http';
import { NotificationMessage } from '@core/notification/notification.models';

export type AiToastKind = 'success' | 'info' | 'error';

const AI_TOAST_MS = 4000;
const AI_ERROR_TOAST_MS = 8000;

export const aiToast = (message: string, kind: AiToastKind, target?: string,
                        action?: {label: string; run: () => void}): NotificationMessage => ({
  message,
  type: kind,
  ...(target ? {target} : {}),
  duration: kind === 'error' ? AI_ERROR_TOAST_MS : AI_TOAST_MS,
  horizontalPosition: 'right',
  verticalPosition: 'bottom',
  panelClass: 'tb-dark-toast',
  ...(action ? {actionLabel: action.label, onAction: action.run} : {})
});

export const AI_SERVICE_FAILURES = ['connection', 'timed-out', 'unavailable'] as const;

export type AiServiceFailure = typeof AI_SERVICE_FAILURES[number];

export const aiServiceFailureOf = (error: unknown): AiServiceFailure | null => {
  if (!(error instanceof HttpErrorResponse)) {
    return null;
  }
  switch (error.status) {
    case 0:
      return 'connection';
    case 504:
      return 'timed-out';
    case 502:
    case 503:
      return 'unavailable';
    default:
      return null;
  }
};

export const aiServiceUnreachable = (error: unknown): boolean => aiServiceFailureOf(error) !== null;

const AI_SERVICE_FAILURE_ICONS: Record<AiServiceFailure, string> = {
  connection: 'wifi_off',
  'timed-out': 'timer_off',
  unavailable: 'cloud_off'
};

export const aiServiceFailureNotice = (failure: AiServiceFailure, action: 'send' | 'answer' | 'again'): {icon: string; key: string} => ({
  icon: AI_SERVICE_FAILURE_ICONS[failure],
  key: action === 'send'
    ? (failure === 'connection' ? 'connection-failed' : 'send-' + failure)
    : action + '-' + failure
});

export const aiServiceSendStillKey = (key: string): string => key + '-still';

export const AI_SERVICE_SEND_FAILURE_KEYS: readonly string[] = AI_SERVICE_FAILURES.flatMap(failure => {
  const {key} = aiServiceFailureNotice(failure, 'send');
  return [key, aiServiceSendStillKey(key)];
});
