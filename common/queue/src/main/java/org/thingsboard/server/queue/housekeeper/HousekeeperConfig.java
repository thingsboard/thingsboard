// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.queue.housekeeper;

import lombok.AccessLevel;
import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTaskType;

import java.util.Set;

@Component
@Getter
public class HousekeeperConfig {

    @Getter(AccessLevel.NONE)
    @Value("${queue.type:}")
    private String queueType;
    @Value("${queue.core.housekeeper.consumers:2}")
    private int consumers;
    @Value("${queue.core.housekeeper.telemetry-bulk-deletion-max-rows:1000000}")
    private long telemetryBulkDeletionMaxRows;
    @Value("${queue.core.housekeeper.disabled-task-types:}")
    private Set<HousekeeperTaskType> disabledTaskTypes;
    @Value("${queue.core.housekeeper.task-processing-timeout-ms:120000}")
    private int taskProcessingTimeout;
    @Value("${queue.core.housekeeper.poll-interval-ms:500}")
    private int pollInterval;
    @Value("${queue.core.housekeeper.task-reprocessing-delay-ms:3000}")
    private int taskReprocessingDelay;
    @Value("${queue.core.housekeeper.max-reprocessing-attempts:10}")
    private int maxReprocessingAttempts;

    public int getConsumers() {
        // consumers of the in-memory queue share one topic queue, so more than one would break the order of tasks with the same key
        return "in-memory".equals(queueType) ? 1 : Math.max(1, consumers);
    }

}
