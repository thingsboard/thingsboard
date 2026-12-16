// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, DestroyRef, HostBinding, OnInit } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EntityTableHeaderComponent } from '@home/components/entity/entity-table-header.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { PlainTextCredentialsCheckResult, SecretStorage } from '@shared/models/secret-storage.models';
import { SecretStorageService } from '@core/http/secret-storage.service';
import { MatDialog } from '@angular/material/dialog';
import { ActivatedRoute, Router } from '@angular/router';
import {
  PlainTextCredentialsDialogComponent,
  PlainTextCredentialsDialogData
} from '@home/pages/secret-storage/plain-text-credentials-dialog.component';

@Component({
    selector: 'tb-secret-storage-table-header',
    templateUrl: './secret-storage-table-header.component.html',
    styleUrls: [],
    standalone: false
})
export class SecretStorageTableHeaderComponent extends EntityTableHeaderComponent<SecretStorage> implements OnInit {

  @HostBinding('style.width') width = '100%';

  plainTextResult: PlainTextCredentialsCheckResult;

  constructor(protected store: Store<AppState>,
              private secretStorageService: SecretStorageService,
              private dialog: MatDialog,
              private route: ActivatedRoute,
              private router: Router,
              private destroyRef: DestroyRef) {
    super(store);
  }

  ngOnInit(): void {
    super.ngOnInit();
    const openOnLoad = this.route.snapshot.queryParamMap.get('plainText') === 'true';
    this.secretStorageService.getPlainTextCredentialsCheckResult({ignoreLoading: true, ignoreErrors: true})
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: result => {
          this.plainTextResult = result;
          if (openOnLoad && result?.active) {
            this.router.navigate([], {relativeTo: this.route, queryParams: {plainText: null},
              queryParamsHandling: 'merge', replaceUrl: true});
            this.openPlainTextCredentials();
          }
        }
      });
  }

  openPlainTextCredentials($event?: Event): void {
    $event?.stopPropagation();
    this.dialog.open<PlainTextCredentialsDialogComponent, PlainTextCredentialsDialogData>(PlainTextCredentialsDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {result: this.plainTextResult}
    });
  }
}
