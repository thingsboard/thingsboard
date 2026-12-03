// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';
import { SharedModule } from '@shared/shared.module';
import { VariableTableHeaderComponent } from '@home/pages/variable/variable-table-header.component';

@NgModule({
  declarations: [
    VariableTableHeaderComponent
  ],
  imports: [
    CommonModule,
    SharedModule
  ]
})
export class VariableModule { }
