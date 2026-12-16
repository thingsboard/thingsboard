// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Inject, Optional, ViewEncapsulation } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { AppState } from '@core/core.state';
import { Router } from '@angular/router';
import { Store } from '@ngrx/store';
import { AddonType } from '@shared/models/subscription.models';
import { TrendzUnavailableReason } from '@shared/models/trendz-analytics.models';
import { escapeHtml } from '@core/utils';
import { TrendzDialogComponent } from '@shared/components/dialog/trendz-dialog.component';

export interface TrendzRequiredDialogData {
  reason?: TrendzUnavailableReason;
  requiredVersion?: string;
}

const reasonTranslationKeys = new Map<TrendzUnavailableReason, string>([
  [TrendzUnavailableReason.NOT_SYNCED, 'trendz-not-synced'],
  [TrendzUnavailableReason.UNREACHABLE, 'trendz-unavailable'],
  [TrendzUnavailableReason.OUTDATED, 'trendz-outdated']
]);

@Component({
    selector: 'tb-trendz-required-dialog',
    templateUrl: './trendz-required-dialog.component.html',
    styleUrls: ['./trendz-required-dialog.component.scss'],
    encapsulation: ViewEncapsulation.None,
    standalone: false
})
export class TrendzRequiredDialogComponent extends TrendzDialogComponent<TrendzRequiredDialogComponent> {

  reason = this.data?.reason;
  requiredVersion = this.data?.requiredVersion;
  requiredVersionHtml = escapeHtml(this.requiredVersion ?? '');
  translationKey = reasonTranslationKeys.get(this.reason) ?? 'trendz-required';
  canRequestAccess = !this.reason;
  canReportIssue = this.reason === TrendzUnavailableReason.NOT_SYNCED || this.reason === TrendzUnavailableReason.UNREACHABLE;
  canRequestUpgrade = this.reason === TrendzUnavailableReason.OUTDATED && !this.isCustomerUser && !!this.requiredVersion;
  showSysAdminPrompt = !this.isCustomerUser && this.reason !== TrendzUnavailableReason.OUTDATED;
  sysAdminActionKey = this.reason ? 'subscription.to-check-connection' : 'subscription.to-enable-it';

  constructor(protected store: Store<AppState>,
              protected router: Router,
              protected dialogRef: MatDialogRef<TrendzRequiredDialogComponent>,
              @Optional() @Inject(MAT_DIALOG_DATA) private data: TrendzRequiredDialogData) {
    super(store, router, dialogRef);
  }

  cancel(): void {
    this.dialogRef.close();
  }

  reportIssue($event: Event) {
    $event?.stopPropagation();
    this.sendRequest(this.notificationService.sendAddonAccessError(AddonType.TRENDZ),
      this.translate.instant('trendz-analytics.service-unavailable-request-sent-title'),
      this.translate.instant('trendz-analytics.service-unavailable-request-sent-message'));
  }

  requestUpgrade($event: Event) {
    $event?.stopPropagation();
    this.sendRequest(this.notificationService.sendTrendzUpgradeRequest(this.requiredVersion),
      this.translate.instant('subscription.upgrade-request-sent-title', {name: this.name}),
      this.translate.instant('subscription.feature-request-sent-text'));
  }
}
