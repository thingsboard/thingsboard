// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { TranslateService } from '@ngx-translate/core';
import { MINUTE } from '@shared/models/time/time.models';
import { NotificationMessage } from '@core/notification/notification.models';

export const HOME_LIST_PREVIEW = 5;
export const HOME_LIST_SLACK = 2;
export const HOME_LIST_LIMIT = 10;

export const homeListPageSize = (expanded: boolean): number => expanded ? HOME_LIST_LIMIT : HOME_LIST_PREVIEW + HOME_LIST_SLACK;

export const homeListFew = (total: number): boolean => total <= HOME_LIST_PREVIEW + HOME_LIST_SLACK;

export const homeListShown = (total: number, expanded: boolean): number => {
  if (homeListFew(total)) {
    return total;
  }
  return expanded ? Math.min(total, HOME_LIST_LIMIT) : HOME_LIST_PREVIEW;
};

const agoText = (translate: TranslateService, ms: number, prefix: string): string => {
  const min = ms / MINUTE;
  if (min < 1) {
    return translate.instant(`${prefix}.now`);
  }
  if (min < 60) {
    return translate.instant(`${prefix}.min`, {count: Math.round(min)});
  }
  if (min < 24 * 60) {
    return translate.instant(`${prefix}.hour`, {count: Math.floor(min / 60)});
  }
  if (min < 7 * 24 * 60) {
    return translate.instant(`${prefix}.day`, {count: Math.floor(min / (24 * 60))});
  }
  return translate.instant(`${prefix}.week`, {count: Math.floor(min / (7 * 24 * 60))});
};

export const homeAgo = (translate: TranslateService, ms: number): string => agoText(translate, ms, 'home.ago');

export const homeElapsed = (translate: TranslateService, ms: number): string => agoText(translate, ms, 'home.elapsed');

const HOME_TOAST_MS = 4000;
const HOME_UNDO_MS = 6000;

export const homeToast = (message: string, undo?: {label: string; action: () => void}): NotificationMessage => ({
  message,
  type: 'info',
  duration: undo ? HOME_UNDO_MS : HOME_TOAST_MS,
  horizontalPosition: 'right',
  verticalPosition: 'bottom',
  panelClass: 'tb-home-toast',
  ...(undo ? {actionLabel: undo.label, onAction: undo.action} : {})
});
