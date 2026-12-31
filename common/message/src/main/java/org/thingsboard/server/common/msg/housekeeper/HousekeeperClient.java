// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.common.msg.housekeeper;

import org.thingsboard.server.common.data.housekeeper.HousekeeperTask;

import java.util.concurrent.CompletableFuture;

public interface HousekeeperClient {

    void submitTask(HousekeeperTask task);

    /**
     * Same as {@link #submitTask}, but the returned future fails if the task was not accepted by the queue.
     */
    default CompletableFuture<Void> submitTaskAsync(HousekeeperTask task) {
        submitTask(task);
        return CompletableFuture.completedFuture(null);
    }

}
