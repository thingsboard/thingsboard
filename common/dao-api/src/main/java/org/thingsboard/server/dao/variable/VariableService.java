// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.variable;

import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.entity.EntityDaoService;

import java.util.Collection;
import java.util.Map;

public interface VariableService extends EntityDaoService {

    Variable saveVariable(TenantId tenantId, Variable variable);

    void deleteVariable(TenantId tenantId, VariableId variableId);

    Variable findVariableById(TenantId tenantId, VariableId variableId);

    PageData<Variable> findVariablesByTenantId(TenantId tenantId, PageLink pageLink);

    /**
     * Returns the values of the given variables of the tenant, keyed by variable name. Names of non-existing variables
     * are left out. Existing variables are served from the variables cache; names that are not cached are read with one query.
     */
    Map<String, String> findValuesByNames(TenantId tenantId, Collection<String> names);

}
