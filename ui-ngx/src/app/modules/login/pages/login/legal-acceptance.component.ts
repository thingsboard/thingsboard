// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, HostBinding, OnInit } from '@angular/core';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { PageComponent } from '@shared/components/page.component';
import { AuthService } from '@core/auth/auth.service';
import { LegalDocumentsService } from '@core/http/legal-documents.service';
import { WhiteLabelingService } from '@core/http/white-labeling.service';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { HttpErrorResponse } from '@angular/common/http';
import {
  LegalDocumentInfo,
  legalDocumentTitleTranslations,
  toAcceptedLegalDocument
} from '@shared/models/legal-documents.models';
import { LoginResponse } from '@shared/models/login.models';
import {
  LegalDocumentDialogComponent,
  LegalDocumentDialogData
} from '@shared/components/legal/legal-document-dialog.component';
import { map } from 'rxjs/operators';

@Component({
  selector: 'tb-legal-acceptance',
  templateUrl: './legal-acceptance.component.html',
  styleUrls: ['./legal-acceptance.component.scss'],
  standalone: false
})
export class LegalAcceptanceComponent extends PageComponent implements OnInit {

  @HostBinding('class') class = 'tb-custom-css';

  documents: LegalDocumentInfo[] = [];
  accepted: {[key: string]: boolean} = {};
  appTitle: string;
  loaded = false;

  constructor(protected store: Store<AppState>,
              private authService: AuthService,
              private legalDocumentsService: LegalDocumentsService,
              private translate: TranslateService,
              private dialog: MatDialog,
              public wl: WhiteLabelingService) {
    super(store);
  }

  ngOnInit() {
    this.loadDocuments();
  }

  get allAccepted(): boolean {
    return this.documents.every(document => this.accepted[document.key]);
  }

  title(document: LegalDocumentInfo): string {
    return document.title ?? this.translate.instant(legalDocumentTitleTranslations.get(document.key));
  }

  openDocument($event: Event, document: LegalDocumentInfo) {
    $event.stopPropagation();
    $event.preventDefault();
    this.dialog.open<LegalDocumentDialogComponent, LegalDocumentDialogData, boolean>(LegalDocumentDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        title: this.title(document),
        text$: this.legalDocumentsService.getPendingLegalDocument(document.key).pipe(map(info => info.text)),
        acceptable: true
      }
    }).afterClosed().subscribe(accepted => {
      if (accepted) {
        this.accepted[document.key] = true;
      }
    });
  }

  accept() {
    this.legalDocumentsService.acceptLegalDocuments(this.documents.map(toAcceptedLegalDocument)).subscribe({
      next: (loginResponse) => this.signIn(loginResponse),
      error: (error: HttpErrorResponse) => {
        if (error.status === 409) {
          this.loadDocuments();
        } else if (!this.loaded) {
          this.authService.logout();
        }
      }
    });
  }

  decline() {
    this.legalDocumentsService.declineLegalDocuments().subscribe({
      next: () => this.authService.logout(),
      error: () => this.authService.logout()
    });
  }

  private loadDocuments() {
    this.legalDocumentsService.getPendingLegalDocuments().subscribe({
      next: info => {
        this.documents = info.documents ?? [];
        this.appTitle = info.appTitle;
        this.accepted = {};
        if (!this.documents.length) {
          this.accept();
        } else {
          this.loaded = true;
        }
      },
      error: () => this.authService.logout()
    });
  }

  private signIn(loginResponse: LoginResponse) {
    this.authService.setUserFromJwtToken(loginResponse.token, loginResponse.refreshToken, true);
  }
}
