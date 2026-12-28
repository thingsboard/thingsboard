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
import { merge, Observable, of } from 'rxjs';
import { catchError, filter, switchMap, tap } from 'rxjs/operators';
import { ActivatedRoute, NavigationSkipped, NavigationSkippedCode, Router } from '@angular/router';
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
    // The notification link (?plainText=true) can be followed while this page is already open. Two cases, and the
    // component is reused in both: the query parameter changes (react to every change, not only the first one), or
    // the address bar already has the parameter, so the router skips the navigation as "same URL" and only reports
    // it as skipped.
    merge(
      this.route.queryParamMap.pipe(filter(params => params.get('plainText') === 'true')),
      this.router.events.pipe(
        filter((event): event is NavigationSkipped =>
          event instanceof NavigationSkipped && event.code === NavigationSkippedCode.IgnoredSameUrlNavigation),
        filter(event => this.router.parseUrl(event.url).queryParamMap.get('plainText') === 'true')
      )
    ).pipe(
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
