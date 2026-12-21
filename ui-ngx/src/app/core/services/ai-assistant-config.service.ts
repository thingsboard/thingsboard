// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { inject, Injectable } from '@angular/core';
import { TranslateService } from '@ngx-translate/core';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { AiAssistantPanelConfig, AiAssistantViewType } from '@shared/models/ai-chat.models';
import { EntityId } from '@shared/models/id/entity-id';
import { HeaderActionDescriptor } from '@home/models/entity/entities-table-config.models';

@Injectable({
  providedIn: 'root'
})
export class AiAssistantConfigService {

  private userPermissionsService = inject(UserPermissionsService);
  private translate = inject(TranslateService);

  configureAction(onAction: ($event: MouseEvent) => void): HeaderActionDescriptor[] {
    return this.userPermissionsService.isAiAvailable() ? [{
      name: this.translate.instant('ai-assistant.configure-with-ai'),
      icon: 'mdi:creation',
      isEnabled: () => true,
      onAction
    }] : [];
  }

  tableConfig(listView: AiAssistantViewType, entityView?: AiAssistantViewType, listEntityId?: EntityId): AiAssistantPanelConfig | null {
    if (!this.userPermissionsService.isAiAvailable()) {
      return null;
    }
    return {
      view: {listView, entityView, listEntityId},
      initialPromptPlaceholder: this.translate.instant('ai-assistant.welcome.placeholder')
    };
  }
}
