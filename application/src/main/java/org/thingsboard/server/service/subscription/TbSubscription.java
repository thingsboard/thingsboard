// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.subscription;

import lombok.Data;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;

import java.util.Objects;
import java.util.function.BiConsumer;

@Data
public abstract class TbSubscription<T> {

    /** Cache the hash code */
    private transient int hash; // Default to 0. The hash code calculated for this object likely never be zero

    private final String serviceId;
    private final String sessionId;
    // Unique within the session; negative values are reserved for notification subscriptions.
    private final int subscriptionId;
    // The cmdId the client addressed the command with; errors must be reported under it.
    private final int clientId;
    private final TenantId tenantId;
    private final EntityId entityId;
    private final TbSubscriptionType type;
    private final BiConsumer<TbSubscription<T>, T> updateProcessor;

    // Boxed so that a builder call that forgets the client id fails here instead of defaulting to 0.
    protected TbSubscription(String serviceId, String sessionId, int subscriptionId, Integer clientId, TenantId tenantId,
                             EntityId entityId, TbSubscriptionType type, BiConsumer<TbSubscription<T>, T> updateProcessor) {
        this.serviceId = serviceId;
        this.sessionId = sessionId;
        this.subscriptionId = subscriptionId;
        this.clientId = Objects.requireNonNull(clientId, "clientId");
        this.tenantId = tenantId;
        this.entityId = entityId;
        this.type = type;
        this.updateProcessor = updateProcessor;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        TbSubscription that = (TbSubscription) o;
        return subscriptionId == that.subscriptionId &&
                sessionId.equals(that.sessionId) &&
                tenantId.equals(that.tenantId) &&
                entityId.equals(that.entityId) &&
                type == that.type;
    }

    @Override
    public int hashCode() {
        if (hash == 0) {
            hash = Objects.hash(sessionId, subscriptionId, tenantId, entityId, type);
        }
        return hash;
    }

}
