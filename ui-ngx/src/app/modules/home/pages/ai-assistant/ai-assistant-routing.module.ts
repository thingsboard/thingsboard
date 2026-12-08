// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, NgModule } from '@angular/core';
import { Router, RouterModule, Routes } from '@angular/router';
import { Authority } from '@shared/models/authority.enum';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { MenuId } from '@core/services/menu.models';
import { NEW_SOLUTION_ID } from '@shared/models/solution-creator.models';

const routes: Routes = [
  {
    path: 'ai-assistant',
    loadChildren: () => import('./ai-assistant-page.module').then(m => m.AiAssistantPageModule),
    data: {
      title: 'ai-assistant.ai-assistant',
      breadcrumb: {
        menuId: MenuId.ai_assistant
      },
      auth: [Authority.TENANT_ADMIN],
      canActivate: (userPermissionsService: UserPermissionsService): boolean => {
        return userPermissionsService.isAiAvailable();
      },
    }
  },
  {
    path: 'ai-solution-creator',
    pathMatch: 'full',
    redirectTo: ({queryParams}) => inject(Router).createUrlTree(['/ai-assistant'], {
      queryParams: {solutionId: queryParams['solutionId'] || NEW_SOLUTION_ID}
    })
  }
];

@NgModule({
  imports: [RouterModule.forChild(routes)],
  exports: [RouterModule],
  providers: []
})
export class AiAssistantRoutingModule { }
