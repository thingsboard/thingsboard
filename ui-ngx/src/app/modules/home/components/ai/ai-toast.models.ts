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

export const aiServiceUnreachable = (error: unknown): boolean =>
  error instanceof HttpErrorResponse && [0, 502, 503, 504].includes(error.status);
