// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Component } from '@angular/core';
import { EntityTableHeaderComponent } from '@home/components/entity/entity-table-header.component';
import { Store } from '@ngrx/store';
import { AppState } from '@core/core.state';
import { Variable } from '@shared/models/variable.models';

@Component({
    selector: 'tb-variable-table-header',
    templateUrl: './variable-table-header.component.html',
    styles: [`
    :host {
        width: 100%;
    }
  `],
    standalone: false
})
export class VariableTableHeaderComponent extends EntityTableHeaderComponent<Variable> {

  constructor(protected store: Store<AppState>) {
    super(store);
  }
}
