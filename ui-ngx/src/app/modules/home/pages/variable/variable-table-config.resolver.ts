// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { ActivatedRouteSnapshot } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { MatDialog } from '@angular/material/dialog';
import { Observable } from 'rxjs';
import {
  CellActionDescriptor,
  defaultEntityTablePermissions,
  EntityTableColumn,
  EntityTableConfig
} from '@home/models/entity/entities-table-config.models';
import { EntityType, entityTypeTranslations } from '@shared/models/entity-type.models';
import { Direction } from '@shared/models/page/sort-order';
import { Operation, Resource } from '@shared/models/security.models';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { VariableService } from '@core/http/variable.service';
import { Variable } from '@shared/models/variable.models';
import { VariableTableHeaderComponent } from '@home/pages/variable/variable-table-header.component';
import { VariableDialogComponent, VariableDialogData } from '@home/pages/variable/variable-dialog.component';

@Injectable()
export class VariablesTableConfigResolver {

  private readonly config: EntityTableConfig<Variable> = new EntityTableConfig<Variable>();

  constructor(private variableService: VariableService,
              private userPermissionsService: UserPermissionsService,
              private translate: TranslateService,
              private dialog: MatDialog) {
    this.config.tableTitle = '';
    this.config.entityType = EntityType.VARIABLE;
    this.config.entityTranslations = entityTypeTranslations.get(EntityType.VARIABLE);
    this.config.headerComponent = VariableTableHeaderComponent;
    this.config.detailsPanelEnabled = false;
    this.config.selectionEnabled = true;
    this.config.searchEnabled = true;
    this.config.rowPointer = true;
    this.config.defaultSortOrder = {property: 'name', direction: Direction.ASC};

    this.config.columns.push(
      new EntityTableColumn<Variable>('name', 'variable.name', '25%', variable => this.escape(variable.name)),
      new EntityTableColumn<Variable>('value', 'variable.value', '45%',
        variable => this.escape(this.truncate(variable.value)), () => ({}), false, () => ({}),
        variable => variable.value?.length > 80 ? variable.value : undefined),
      new EntityTableColumn<Variable>('description', 'variable.description', '30%',
        variable => this.escape(this.truncate(variable.description)),
        () => ({}), false, () => ({}),
        variable => variable.description?.length > 80 ? variable.description : undefined)
    );

    this.config.addEntity = () => this.openVariableDialog(null, true);
    this.config.entitiesFetchFunction = pageLink => this.variableService.getVariables(pageLink);
    this.config.deleteEntityTitle = variable =>
      this.translate.instant('variable.delete-variable-title', {variableName: variable.name});
    this.config.deleteEntityContent = () => this.translate.instant('variable.delete-variable-text');
    this.config.deleteEntitiesTitle = count => this.translate.instant('variable.delete-variables-title', {count});
    this.config.deleteEntitiesContent = () => this.translate.instant('variable.delete-variables-text');
    this.config.deleteEntity = id => this.variableService.deleteVariable(id.id);

    this.config.cellActionDescriptors = this.configureCellActions();
    this.config.handleRowClick = ($event, variable) => {
      this.editVariable($event, variable);
      return true;
    };
  }

  resolve(_route: ActivatedRouteSnapshot): EntityTableConfig<Variable> {
    this.config.addEnabled = true;
    this.config.entitiesDeleteEnabled = true;
    this.config.deleteEnabled = () => true;
    defaultEntityTablePermissions(this.userPermissionsService, this.config);
    return this.config;
  }

  private configureCellActions(): Array<CellActionDescriptor<Variable>> {
    return [
      {
        name: this.translate.instant('action.edit'),
        icon: 'edit',
        isEnabled: () => true,
        onAction: ($event, entity) => this.editVariable($event, entity)
      }
    ];
  }

  // Table cells are rendered as trusted HTML, values are plain text and must be escaped.
  private escape(text: string): string {
    return (text ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  private truncate(text: string): string {
    if (text && text.length > 80) {
      return text.substring(0, 80) + '…';
    }
    return text ?? '';
  }

  private editVariable($event: Event, variable: Variable): void {
    $event?.stopPropagation();
    this.openVariableDialog(variable, false).subscribe(res => res ? this.config.updateData() : null);
  }

  private openVariableDialog(variable: Variable, isAdd: boolean): Observable<Variable> {
    return this.dialog.open<VariableDialogComponent, VariableDialogData, Variable>(VariableDialogComponent, {
      disableClose: true,
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data: {
        variable,
        isAdd,
        readonly: !isAdd && !this.userPermissionsService.hasGenericPermission(Resource.VARIABLE, Operation.WRITE)
      }
    }).afterClosed();
  }
}
