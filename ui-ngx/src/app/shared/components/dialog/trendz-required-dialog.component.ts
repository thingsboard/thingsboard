// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Inject, Optional, ViewEncapsulation } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { DialogComponent } from '@shared/components/dialog.component';
import { AppState } from '@core/core.state';
import { Router } from '@angular/router';
import { Store } from '@ngrx/store';
import { AuthService } from '@core/auth/auth.service';
import { DialogService } from '@core/services/dialog.service';
import { TranslateService } from '@ngx-translate/core';
import { NotificationService } from '@core/http/notification.service';
import { AddonType } from '@shared/models/subscription.models';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { Authority } from '@shared/models/authority.enum';
import { WhiteLabelingService } from '@core/http/white-labeling.service';
import { TrendzUnavailableReason } from '@shared/models/trendz-analytics.models';
import { escapeHtml } from '@core/utils';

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
    styleUrls: ['./entity-limit-exceeded-dialog.component.scss', './trendz-required-dialog.component.scss'],
    encapsulation: ViewEncapsulation.None,
    standalone: false
})
export class TrendzRequiredDialogComponent extends DialogComponent<TrendzRequiredDialogComponent> {

  isCustomerUser = getCurrentAuthUser(this.store).authority === Authority.CUSTOMER_USER;
  name = this.translate.instant(this.wl.getTrendzName());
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
              @Optional() @Inject(MAT_DIALOG_DATA) private data: TrendzRequiredDialogData,
              private authService: AuthService,
              private dialogs: DialogService,
              private translate: TranslateService,
              private notificationService: NotificationService,
              private wl: WhiteLabelingService) {
    super(store, router, dialogRef);
  }

  cancel(): void {
    this.dialogRef.close();
  }

  requestAccess($event: Event) {
    if ($event) {
      $event.stopPropagation();
    }
    this.notificationService.sendAddonAccessRequest(AddonType.TRENDZ).subscribe(() => {
      this.dialogRef.close();
      this.dialogs.alert(
        this.translate.instant('subscription.feature-request-sent-title', {
          addonName: this.translate.instant('subscription.name-addon', {name: this.name})
        }),
        this.translate.instant('subscription.feature-request-sent-text'),
        this.translate.instant('action.close')
      );
    });
  }

  reportIssue($event: Event) {
    if ($event) {
      $event.stopPropagation();
    }
    this.notificationService.sendAddonAccessError(AddonType.TRENDZ).subscribe(() => {
      this.dialogRef.close();
      this.dialogs.alert(
        this.translate.instant('trendz-analytics.service-unavailable-request-sent-title'),
        this.translate.instant('trendz-analytics.service-unavailable-request-sent-message'),
        this.translate.instant('action.close')
      );
    });
  }

  requestUpgrade($event: Event) {
    if ($event) {
      $event.stopPropagation();
    }
    this.notificationService.sendTrendzUpgradeRequest(this.requiredVersion).subscribe(() => {
      this.dialogRef.close();
      this.dialogs.alert(
        this.translate.instant('subscription.upgrade-request-sent-title', {name: this.name}),
        this.translate.instant('subscription.feature-request-sent-text'),
        this.translate.instant('action.close')
      );
    });
  }

  loginAsSysAdmin($event: Event) {
    if ($event) {
      $event.preventDefault();
      $event.stopPropagation();
    }
    this.authService.redirectUrl = '/trendzSettings';
    this.authService.logout();
  }
}
