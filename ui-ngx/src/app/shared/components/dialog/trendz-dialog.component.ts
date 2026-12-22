// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Directive, inject } from '@angular/core';
import { MatDialogRef } from '@angular/material/dialog';
import { Router } from '@angular/router';
import { Store } from '@ngrx/store';
import { Observable } from 'rxjs';
import { TranslateService } from '@ngx-translate/core';
import { DialogComponent } from '@shared/components/dialog.component';
import { AppState } from '@core/core.state';
import { AuthService } from '@core/auth/auth.service';
import { DialogService } from '@core/services/dialog.service';
import { NotificationService } from '@core/http/notification.service';
import { WhiteLabelingService } from '@core/http/white-labeling.service';
import { getCurrentAuthUser } from '@core/auth/auth.selectors';
import { Authority } from '@shared/models/authority.enum';
import { AddonType } from '@shared/models/subscription.models';

@Directive()
export abstract class TrendzDialogComponent<T> extends DialogComponent<T> {

  protected authService = inject(AuthService);
  protected dialogs = inject(DialogService);
  protected translate = inject(TranslateService);
  protected notificationService = inject(NotificationService);
  protected wl = inject(WhiteLabelingService);

  isCustomerUser = getCurrentAuthUser(this.store).authority === Authority.CUSTOMER_USER;
  name = this.translate.instant(this.wl.getTrendzName());

  protected closeOnRequestSent = true;

  protected constructor(protected store: Store<AppState>,
                        protected router: Router,
                        protected dialogRef: MatDialogRef<T>) {
    super(store, router, dialogRef);
  }

  requestAccess($event: Event) {
    $event?.stopPropagation();
    this.sendRequest(this.notificationService.sendAddonAccessRequest(AddonType.TRENDZ),
      this.translate.instant('subscription.feature-request-sent-title', {
        addonName: this.translate.instant('subscription.name-addon', {name: this.name})
      }),
      this.translate.instant('subscription.feature-request-sent-text'));
  }

  loginAsSysAdmin($event: Event) {
    $event?.preventDefault();
    $event?.stopPropagation();
    this.authService.redirectUrl = '/trendzSettings';
    this.authService.logout();
  }

  protected sendRequest(request: Observable<unknown>, title: string, text: string) {
    request.subscribe(() => {
      if (this.closeOnRequestSent) {
        this.dialogRef.close();
      }
      this.dialogs.alert(title, text, this.translate.instant('action.close'));
    });
  }
}
