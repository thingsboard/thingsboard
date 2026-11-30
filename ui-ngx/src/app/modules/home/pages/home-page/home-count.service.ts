// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
import { DestroyRef, inject, Injectable, NgZone } from '@angular/core';
import { TelemetryWebsocketService } from '@core/ws/telemetry-websocket.service';
import { EntityCountCmd, TelemetrySubscriber } from '@shared/models/telemetry/telemetry.models';
import { AliasFilterType } from '@shared/models/alias.models';
import { EntityType } from '@shared/models/entity-type.models';
import { KeyFilter } from '@shared/models/query/query.models';

interface SharedCount {
  subscriber: TelemetrySubscriber;
  listeners: Set<(count: number) => void>;
  last?: number;
}

@Injectable({
  providedIn: 'root'
})
export class HomeCountService {

  private telemetryWsService = inject(TelemetryWebsocketService);
  private zone = inject(NgZone);
  private counts = new Map<string, SharedCount>();

  watchEntityCount(entityType: EntityType, onCount: (count: number) => void, destroyRef: DestroyRef, keyFilters?: KeyFilter[]): () => void {
    const key = JSON.stringify([entityType, keyFilters ?? null]);
    let shared = this.counts.get(key);
    if (!shared) {
      const cmd = new EntityCountCmd();
      cmd.query = {entityFilter: {type: AliasFilterType.entityType, entityType}, keyFilters};
      const subscriber = new TelemetrySubscriber(this.telemetryWsService, this.zone);
      subscriber.subscriptionCommands.push(cmd);
      const created: SharedCount = {subscriber, listeners: new Set()};
      subscriber.entityCount$.subscribe(update => {
        created.last = update.count ?? 0;
        created.listeners.forEach(listener => listener(created.last));
      });
      subscriber.subscribe();
      this.counts.set(key, created);
      shared = created;
    } else if (shared.last !== undefined) {
      onCount(shared.last);
    }
    shared.listeners.add(onCount);
    let released = false;
    const release = () => {
      if (released) {
        return;
      }
      released = true;
      shared.listeners.delete(onCount);
      if (!shared.listeners.size) {
        shared.subscriber.unsubscribe();
        this.counts.delete(key);
      }
    };
    destroyRef.onDestroy(release);
    return release;
  }
}
