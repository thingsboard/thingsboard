// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { map } from 'rxjs/operators';
import { of } from 'rxjs';
import { Operation } from '@shared/models/security.models';
import { EntityType } from '@shared/models/entity-type.models';
import { DeviceService } from '@core/http/device.service';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { TranslateService } from '@ngx-translate/core';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { EntityGroupInfo } from '@shared/models/entity-group.models';

interface GenerateDashboardOptions {
  deviceId: string;
  deviceName?: string;
  keys?: string[];
  beforeCompose?: () => void;
}

interface AllowDashboardGenerateOptions {
  entityGroup?: EntityGroupInfo;
  requireTelemetry?: boolean;
}

@Injectable({
  providedIn: 'root',
})
export class AiDashboardGenerationService {

  constructor(private deviceService: DeviceService,
              private panelService: AiAssistantPanelService,
              private translate: TranslateService,
              private userPermissionsService: UserPermissionsService) {
  }

  askInChat(opts: GenerateDashboardOptions): void {
    const name$ = opts.deviceName ? of(opts.deviceName) : this.deviceService.getDevice(opts.deviceId, {ignoreLoading: true}).pipe(map(device => device.name));
    name$.subscribe(name => {
      opts.beforeCompose?.();
      const keys = (opts.keys ?? []).filter(Boolean);
      this.panelService.ask(keys.length
        ? this.translate.instant('ai-assistant.ask.device-dashboard-keys', {name, keys: keys.join(', ')})
        : this.translate.instant('ai-assistant.ask.device-dashboard', {name}));
    });
  }

  isAllowedDashboardGenerate(opts: AllowDashboardGenerateOptions = {}): boolean {
    const allowed = this.userPermissionsService.isAiAvailable(Operation.WRITE)
      && this.userPermissionsService.hasEntityTypeOperationPermission(EntityType.DASHBOARD, Operation.WRITE)
      && this.userPermissionsService.hasEntityTypeOperationPermission(EntityType.DEVICE, Operation.READ_ATTRIBUTES, opts.entityGroup);
    if (!opts.requireTelemetry) {
      return allowed;
    }
    return allowed
      && this.userPermissionsService.hasEntityTypeOperationPermission(EntityType.DEVICE, Operation.READ_TELEMETRY, opts.entityGroup);
  }
}
