// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, DestroyRef, HostBinding, OnInit } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { EntityTableHeaderComponent } from '@home/components/entity/entity-table-header.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { PlainTextCredentialsCheckResult, SecretStorage } from '@shared/models/secret-storage.models';
import { SecretStorageService } from '@core/http/secret-storage.service';
import { MatDialog, MatDialogRef, MatDialogState } from '@angular/material/dialog';
import { Observable, of } from 'rxjs';
import { catchError, filter, switchMap, tap } from 'rxjs/operators';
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

  private plainTextDialog: MatDialogRef<PlainTextCredentialsDialogComponent>;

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
    this.loadPlainTextResult().pipe(takeUntilDestroyed(this.destroyRef)).subscribe();
    // The notification link (?plainText=true) can be followed while this page is already open: the component is
    // reused and only the query parameter changes, so react to every change instead of reading it once.
    this.route.queryParamMap.pipe(
      filter(params => params.get('plainText') === 'true'),
      switchMap(() => this.loadPlainTextResult()),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(result => {
      this.router.navigate([], {relativeTo: this.route, queryParams: {plainText: null},
        queryParamsHandling: 'merge', replaceUrl: true});
      if (result?.active) {
        this.openPlainTextCredentials();
      }
    });
  }

  private loadPlainTextResult(): Observable<PlainTextCredentialsCheckResult> {
    return this.secretStorageService.getPlainTextCredentialsCheckResult({ignoreLoading: true, ignoreErrors: true}).pipe(
      tap(result => this.plainTextResult = result),
      catchError(() => of(null))
    );
  }

  openPlainTextCredentials($event?: Event): void {
    $event?.stopPropagation();
    if (this.plainTextDialog?.getState() === MatDialogState.OPEN) {
      return;
    }
    this.plainTextDialog = this.dialog.open<PlainTextCredentialsDialogComponent, PlainTextCredentialsDialogData>(PlainTextCredentialsDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {result: this.plainTextResult}
    });
  }
}
