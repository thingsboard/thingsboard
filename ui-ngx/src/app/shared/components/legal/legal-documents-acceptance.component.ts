// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Input } from '@angular/core';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { Observable } from 'rxjs';
import { LegalDocumentInfo, legalDocumentTitleTranslations } from '@shared/models/legal-documents.models';
import {
  LegalDocumentDialogComponent,
  LegalDocumentDialogData
} from '@shared/components/legal/legal-document-dialog.component';

@Component({
  selector: 'tb-legal-documents-acceptance',
  templateUrl: './legal-documents-acceptance.component.html',
  styleUrls: ['./legal-documents-acceptance.component.scss'],
  standalone: false
})
export class LegalDocumentsAcceptanceComponent {

  @Input() documents: LegalDocumentInfo[] = [];
  @Input() textLoader: (key: string) => Observable<string>;

  constructor(private dialog: MatDialog,
              private translate: TranslateService) {
  }

  title(document: LegalDocumentInfo): string {
    return document.title ?? this.translate.instant(legalDocumentTitleTranslations.get(document.key));
  }

  openDocument($event: Event, document: LegalDocumentInfo) {
    $event.preventDefault();
    this.dialog.open<LegalDocumentDialogComponent, LegalDocumentDialogData, boolean>(LegalDocumentDialogComponent, {
      disableClose: false,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        title: this.title(document),
        text$: this.textLoader(document.key)
      }
    });
  }
}
