// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { Injectable } from '@angular/core';
import { createDefaultEntityDataPageLink, singleEntityFilterFromDeviceId } from '@shared/models/query/query.models';
import { map } from 'rxjs/operators';
import { forkJoin, of } from 'rxjs';
import {
  AiNoTelemetryModalComponent,
  AiNoTelemetryModalData
} from '@home/components/ai/ai-no-telemetry-modal.component';
import { Operation } from '@shared/models/security.models';
import { EntityType } from '@shared/models/entity-type.models';
import { EntityService } from '@core/http/entity.service';
import { DeviceService } from '@core/http/device.service';
import { AiAssistantPanelService } from '@core/services/ai-assistant-panel.service';
import { MatDialog } from '@angular/material/dialog';
import { TranslateService } from '@ngx-translate/core';
import { UserPermissionsService } from '@core/http/user-permissions.service';
import { EntityGroupInfo } from '@shared/models/entity-group.models';

interface GenerateDashboardOptions {
  deviceId: string;
  deviceName?: string;
  keys?: string[];
  checkTelemetry?: boolean;
  noTelemetry?: AiNoTelemetryModalData;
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

  constructor(private entityService: EntityService,
              private deviceService: DeviceService,
              private dialog: MatDialog,
              private panelService: AiAssistantPanelService,
              private translate: TranslateService,
              private userPermissionsService: UserPermissionsService) {
  }

  askInChat(opts: GenerateDashboardOptions): void {
    const telemetry$ = opts.checkTelemetry === false ? of(true) : this.entityService.findEntityKeysByQueryV2({
      entityFilter: singleEntityFilterFromDeviceId(opts.deviceId),
      pageLink: createDefaultEntityDataPageLink(1),
    }, true, false).pipe(map(res => res.timeseries.length > 0));
    const name$ = opts.deviceName ? of(opts.deviceName) : this.deviceService.getDevice(opts.deviceId, {ignoreLoading: true}).pipe(map(device => device.name));
    forkJoin([telemetry$, name$]).subscribe(([hasTelemetry, name]) => {
      if (!hasTelemetry) {
        this.openNoTelemetryModal(opts.noTelemetry ?? {});
        return;
      }
      opts.beforeCompose?.();
      const keys = (opts.keys ?? []).filter(Boolean);
      this.panelService.compose(keys.length
        ? this.translate.instant('ai-assistant.ask.device-dashboard-keys', {name, keys: keys.join(', ')})
        : this.translate.instant('ai-assistant.ask.device-dashboard', {name}));
    });
  }

  openNoTelemetryModal(data: AiNoTelemetryModalData): void {
    this.dialog.open(AiNoTelemetryModalComponent, {
      panelClass: ['tb-dialog', 'tb-fullscreen-dialog'],
      data,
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
