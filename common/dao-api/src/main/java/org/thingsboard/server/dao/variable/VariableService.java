// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.variable;

import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.entity.EntityDaoService;

import java.util.Map;

public interface VariableService extends EntityDaoService {

    Variable saveVariable(TenantId tenantId, Variable variable);

    void deleteVariable(TenantId tenantId, VariableId variableId);

    Variable findVariableById(TenantId tenantId, VariableId variableId);

    Variable findVariableByTenantIdAndName(TenantId tenantId, String name);

    PageData<Variable> findVariablesByTenantId(TenantId tenantId, PageLink pageLink);

    /**
     * Returns the values of all variables of the tenant, keyed by variable name. Served from the per-tenant variables
     * cache. The returned map is read-only.
     */
    Map<String, String> findValuesByTenantId(TenantId tenantId);

}
