// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Inject } from '@angular/core';
import { DialogComponent } from '@shared/components/dialog.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { Router } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialog, MatDialogRef } from '@angular/material/dialog';
import { Observable } from 'rxjs';
import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import {
  Variable,
  VARIABLE_DESCRIPTION_MAX_LENGTH,
  VARIABLE_NAME_MAX_LENGTH,
  VARIABLE_NAME_PATTERN,
  VARIABLE_VALUE_MAX_LENGTH,
  variablePlaceholder
} from '@shared/models/variable.models';
import { DashboardVariablesService } from '@core/services/dashboard-variables.service';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

export interface VariableDialogData {
  variable?: Variable;
  isAdd: boolean;
  readonly: boolean;
}

/**
 * Opens the variable dialog; the Variables page and the widget "not set" overlay both use it.
 * Emits the saved variable, or null when the dialog was closed without saving.
 */
export const openVariableDialog = (dialog: MatDialog, data: VariableDialogData): Observable<Variable> =>
  dialog.open<VariableDialogComponent, VariableDialogData, Variable>(VariableDialogComponent, {
    disableClose: true,
    panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
    data
  }).afterClosed();

@Component({
    selector: 'tb-variable-dialog',
    templateUrl: './variable-dialog.component.html',
    styleUrls: [],
    standalone: false
})
export class VariableDialogComponent extends DialogComponent<VariableDialogComponent, Variable> {

  readonly valueMaxLength = VARIABLE_VALUE_MAX_LENGTH;
  readonly descriptionMaxLength = VARIABLE_DESCRIPTION_MAX_LENGTH;

  variableForm: FormGroup;
  isAdd: boolean;
  readonly: boolean;
  dialogTitle: string;
  /** Placeholder for the entered name, or null while the name is not valid. */
  placeholder: string = null;

  constructor(protected store: Store<AppState>,
              protected router: Router,
              protected dialogRef: MatDialogRef<VariableDialogComponent, Variable>,
              @Inject(MAT_DIALOG_DATA) public data: VariableDialogData,
              private fb: FormBuilder,
              private dashboardVariablesService: DashboardVariablesService) {
    super(store, router, dialogRef);
    this.isAdd = data.isAdd;
    this.readonly = data.readonly;
    this.dialogTitle = this.isAdd ? 'variable.add' : (this.readonly ? 'variable.view' : 'variable.edit');
    const variable = data.variable;
    this.variableForm = this.fb.group({
      name: [variable?.name ?? '', [Validators.required, Validators.maxLength(VARIABLE_NAME_MAX_LENGTH),
        Validators.pattern(VARIABLE_NAME_PATTERN)]],
      value: [variable?.value ?? '', [Validators.maxLength(VARIABLE_VALUE_MAX_LENGTH)]],
      description: [variable?.description ?? '', [Validators.maxLength(VARIABLE_DESCRIPTION_MAX_LENGTH)]]
    });
    this.updatePlaceholder(this.variableForm.get('name').value);
    this.variableForm.get('name').valueChanges.pipe(takeUntilDestroyed()).subscribe(name => this.updatePlaceholder(name));
    if (!this.isAdd) {
      // Renaming would silently break every ${tbvar:name} placeholder that references the variable.
      this.variableForm.get('name').disable({emitEvent: false});
    }
    if (this.readonly) {
      this.variableForm.disable({emitEvent: false});
    }
  }

  private updatePlaceholder(name: string) {
    this.placeholder = name && VARIABLE_NAME_PATTERN.test(name) ? variablePlaceholder(name) : null;
  }

  cancel(): void {
    this.dialogRef.close(null);
  }

  save(): void {
    if (this.variableForm.invalid || this.readonly) {
      return;
    }
    const formValue = this.variableForm.getRawValue();
    const variable: Variable = {
      ...(this.data.variable ?? {}),
      name: formValue.name,
      value: formValue.value ?? '',
      description: formValue.description?.trim() ? formValue.description.trim() : null
    } as Variable;
    this.dashboardVariablesService.saveVariable(variable).subscribe(saved => this.dialogRef.close(saved));
  }
}
