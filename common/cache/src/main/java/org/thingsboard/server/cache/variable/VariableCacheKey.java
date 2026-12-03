// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.cache.variable;

import org.jetbrains.annotations.NotNull;
import org.thingsboard.server.common.data.id.TenantId;

import java.io.Serializable;

public record VariableCacheKey(TenantId tenantId, String name) implements Serializable {

    /**
     * The tenant id is a Redis hash tag, so all keys of one tenant map to the same Redis cluster slot and can be
     * watched in one transaction (see VariableServiceImpl.findValuesByNames).
     */
    @NotNull
    @Override
    public String toString() {
        return "{" + tenantId + "}_" + name;
    }

}
