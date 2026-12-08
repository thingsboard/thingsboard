// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Inject, OnInit } from '@angular/core';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { Router } from '@angular/router';
import { Observable } from 'rxjs';
import { DialogComponent } from '@shared/components/dialog.component';

export interface LegalDocumentDialogData {
  title: string;
  text$: Observable<string>;
  acceptable?: boolean;
}

@Component({
  selector: 'tb-legal-document-dialog',
  templateUrl: './legal-document-dialog.component.html',
  styleUrls: ['./legal-document-dialog.component.scss'],
  standalone: false
})
export class LegalDocumentDialogComponent extends DialogComponent<LegalDocumentDialogComponent, boolean> implements OnInit {

  text: string;
  loaded = false;

  constructor(protected store: Store<AppState>,
              protected router: Router,
              @Inject(MAT_DIALOG_DATA) public data: LegalDocumentDialogData,
              public dialogRef: MatDialogRef<LegalDocumentDialogComponent, boolean>) {
    super(store, router, dialogRef);
  }

  ngOnInit(): void {
    this.data.text$.subscribe({
      next: (text) => {
        this.text = text;
        this.loaded = true;
      },
      error: () => this.dialogRef.close(false)
    });
  }

  close(): void {
    this.dialogRef.close(false);
  }

  accept(): void {
    this.dialogRef.close(true);
  }
}
