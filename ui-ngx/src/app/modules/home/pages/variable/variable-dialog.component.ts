// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component, Inject } from '@angular/core';
import { DialogComponent } from '@shared/components/dialog.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { Router } from '@angular/router';
import { MAT_DIALOG_DATA, MatDialogRef } from '@angular/material/dialog';
import { FormBuilder, FormGroup, Validators } from '@angular/forms';
import {
  Variable,
  VARIABLE_DESCRIPTION_MAX_LENGTH,
  VARIABLE_NAME_MAX_LENGTH,
  VARIABLE_NAME_PATTERN,
  VARIABLE_VALUE_MAX_LENGTH,
  variablePlaceholder
} from '@shared/models/variable.models';
import { VariableService } from '@core/http/variable.service';

export interface VariableDialogData {
  variable?: Variable;
  isAdd: boolean;
  readonly: boolean;
}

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

  constructor(protected store: Store<AppState>,
              protected router: Router,
              protected dialogRef: MatDialogRef<VariableDialogComponent, Variable>,
              @Inject(MAT_DIALOG_DATA) public data: VariableDialogData,
              private fb: FormBuilder,
              private variableService: VariableService) {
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
    if (!this.isAdd) {
      // Renaming would silently break every ${tbvar:name} placeholder that references the variable.
      this.variableForm.get('name').disable({emitEvent: false});
    }
    if (this.readonly) {
      this.variableForm.disable({emitEvent: false});
    }
  }

  get placeholder(): string {
    const name: string = this.variableForm.get('name').value;
    return variablePlaceholder(name && VARIABLE_NAME_PATTERN.test(name) ? name : '<name>');
  }

  get placeholderValid(): boolean {
    const name: string = this.variableForm.get('name').value;
    return !!name && VARIABLE_NAME_PATTERN.test(name);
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
      name: formValue.name.trim(),
      value: formValue.value ?? '',
      description: formValue.description?.trim() ? formValue.description.trim() : null
    } as Variable;
    this.variableService.saveVariable(variable).subscribe(
      saved => this.dialogRef.close(saved)
    );
  }
}
