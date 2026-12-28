// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.housekeeper.processor;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTask;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTaskType;
import org.thingsboard.server.common.data.housekeeper.LatestTsDeletionHousekeeperTask;
import org.thingsboard.server.common.data.housekeeper.TsHistoryDeletionHousekeeperTask;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.timeseries.TimeseriesService;
import org.thingsboard.server.queue.housekeeper.HousekeeperConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

@Component
@RequiredArgsConstructor
@Slf4j
public class TelemetryDeletionTaskProcessor extends HousekeeperTaskProcessor<HousekeeperTask> {

    private final TimeseriesService timeseriesService;
    private final HousekeeperConfig config;

    @Override
    public void process(HousekeeperTask task) throws Exception {
        TenantId tenantId = task.getTenantId();
        EntityId entityId = task.getEntityId();

        boolean historyDisabled = config.getDisabledTaskTypes().contains(HousekeeperTaskType.DELETE_TS_HISTORY);
        if (!historyDisabled && !wait(timeseriesService.removeAllHistory(tenantId, entityId, config.getTelemetryBulkDeletionMaxRows()))) {
            submitTasksPerKey(tenantId, entityId);
            return;
        }
        // only after the history: latest values are the only source of keys for the deletion per key
        if (!config.getDisabledTaskTypes().contains(HousekeeperTaskType.DELETE_LATEST_TS)) {
            wait(timeseriesService.removeAllLatest(tenantId, entityId));
        }
        log.debug("[{}][{}][{}] Deleted telemetry", tenantId, entityId.getEntityType(), entityId);
    }

    private void submitTasksPerKey(TenantId tenantId, EntityId entityId) throws Exception {
        List<String> keys = timeseriesService.findAllKeysByEntityIds(tenantId, List.of(entityId));
        List<CompletableFuture<Void>> futures = new ArrayList<>(keys.size() * 2);
        for (String key : keys) {
            futures.add(housekeeperClient.submitTaskAsync(new TsHistoryDeletionHousekeeperTask(tenantId, entityId, key)));
            futures.add(housekeeperClient.submitTaskAsync(new LatestTsDeletionHousekeeperTask(tenantId, entityId, key)));
        }
        wait(CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)));
        log.trace("[{}][{}][{}] Submitted latest and ts history deletion tasks for {} keys", tenantId, entityId.getEntityType(), entityId, keys.size());
    }

    @Override
    public HousekeeperTaskType getTaskType() {
        return HousekeeperTaskType.DELETE_TELEMETRY;
    }

}
