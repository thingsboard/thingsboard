// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.variable;

import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.Dao;

import java.util.Collection;
import java.util.List;

public interface VariableDao extends Dao<Variable> {

    PageData<Variable> findByTenantId(TenantId tenantId, PageLink pageLink);

    List<Variable> findByTenantIdAndNames(TenantId tenantId, Collection<String> names);

    List<String> findNamesByTenantId(TenantId tenantId);

    Variable findByTenantIdAndName(TenantId tenantId, String name);

    void deleteByTenantId(TenantId tenantId);

}
