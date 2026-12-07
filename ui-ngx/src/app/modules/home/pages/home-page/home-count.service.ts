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
    const key = this.key(entityType, keyFilters);
    let shared = this.counts.get(key);
    if (!shared) {
      shared = {subscriber: null, listeners: new Set()};
      this.start(shared, entityType, keyFilters);
      this.counts.set(key, shared);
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

  reread(entityType: EntityType, keyFilters?: KeyFilter[]): void {
    const shared = this.counts.get(this.key(entityType, keyFilters));
    if (shared && shared.last === undefined) {
      shared.subscriber.unsubscribe();
      this.start(shared, entityType, keyFilters);
    }
  }

  private start(shared: SharedCount, entityType: EntityType, keyFilters?: KeyFilter[]): void {
    const cmd = new EntityCountCmd();
    cmd.query = {entityFilter: {type: AliasFilterType.entityType, entityType}, keyFilters};
    const subscriber = new TelemetrySubscriber(this.telemetryWsService, this.zone);
    subscriber.subscriptionCommands.push(cmd);
    subscriber.entityCount$.subscribe(update => {
      shared.last = update.count ?? 0;
      shared.listeners.forEach(listener => listener(shared.last));
    });
    subscriber.subscribe();
    shared.subscriber = subscriber;
  }

  private key(entityType: EntityType, keyFilters?: KeyFilter[]): string {
    return JSON.stringify([entityType, keyFilters ?? null]);
  }
}
