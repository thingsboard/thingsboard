// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Routes } from '@angular/router';
import { EntitiesTableComponent } from '@home/components/entity/entities-table.component';
import { Authority } from '@shared/models/authority.enum';
import { MenuId } from '@core/services/menu.models';
import { VariablesTableConfigResolver } from '@home/pages/variable/variable-table-config.resolver';

export const variablesRoutes: Routes = [
  {
    path: 'variables',
    component: EntitiesTableComponent,
    data: {
      auth: [Authority.TENANT_ADMIN],
      title: 'variable.variables',
      breadcrumb: {
        menuId: MenuId.variables
      }
    },
    resolve: {
      entitiesTableConfig: VariablesTableConfigResolver
    }
  }
];

