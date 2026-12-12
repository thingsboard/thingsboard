// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, ViewEncapsulation } from '@angular/core';
import { MatDialogRef } from '@angular/material/dialog';
import { AppState } from '@core/core.state';
import { Router } from '@angular/router';
import { Store } from '@ngrx/store';
import { TrendzDialogComponent } from '@shared/components/dialog/trendz-dialog.component';

@Component({
    selector: 'tb-request-trendz-dialog',
    templateUrl: './request-trendz-dialog.component.html',
    styleUrls: ['./request-feature-dialog-styles.scss'],
    encapsulation: ViewEncapsulation.None,
    standalone: false
})
export class RequestTrendzDialogComponent extends TrendzDialogComponent<RequestTrendzDialogComponent> {

  // Shown in place of the Trendz page, so it stays open after a request.
  protected closeOnRequestSent = false;

  constructor(protected store: Store<AppState>,
              protected router: Router,
              protected dialogRef: MatDialogRef<RequestTrendzDialogComponent>) {
    super(store, router, dialogRef);
  }

  learnMore($event: Event) {
    $event?.stopPropagation();
    window.open(`${this.wl.getHelpLinkBaseUrl()}/docs/trendz/`, '_blank');
  }
}
