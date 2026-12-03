// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.cache.variable;

import org.thingsboard.server.common.data.id.TenantId;

import java.util.Collection;

public record VariableCacheEvictEvent(TenantId tenantId, Collection<String> names) {

}
