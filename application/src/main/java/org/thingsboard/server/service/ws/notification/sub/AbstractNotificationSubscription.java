// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.ws.notification.sub;


import lombok.Getter;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.service.subscription.TbSubscription;
import org.thingsboard.server.service.subscription.TbSubscriptionType;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

@Getter
public abstract class AbstractNotificationSubscription<T> extends TbSubscription<T> {

    protected final AtomicInteger sequence = new AtomicInteger();
    protected final AtomicInteger totalUnreadCounter = new AtomicInteger();
    private final int cmdId;

    public AbstractNotificationSubscription(String serviceId, String sessionId, int cmdId, TenantId tenantId, EntityId entityId, TbSubscriptionType type, BiConsumer<TbSubscription<T>, T> updateProcessor) {
        super(serviceId, sessionId, toSubscriptionId(cmdId), tenantId, entityId, type, updateProcessor);
        this.cmdId = cmdId;
    }

    @Override
    public int getClientId() {
        return cmdId;
    }

    public static final String INVALID_CMD_ID_ERROR = "cmdId must be positive";

    public static boolean isValidCmdId(int cmdId) {
        return cmdId > 0;
    }

    // Negative ids are reserved for notification subscriptions; the session sequence hands out positive ids to all others.
    public static int toSubscriptionId(int cmdId) {
        if (!isValidCmdId(cmdId)) {
            throw new IllegalArgumentException(INVALID_CMD_ID_ERROR + ": " + cmdId);
        }
        return -cmdId;
    }

}
