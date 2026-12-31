// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.queue.common.consumer;

import java.io.Serializable;

public enum QueueTaskType implements Serializable {

    UPDATE_PARTITIONS, UPDATE_CONFIG, DELETE,
    ADD_PARTITIONS, REMOVE_PARTITIONS, DELETE_PARTITIONS,
    RETRY_FAILED_PARTITIONS

}
