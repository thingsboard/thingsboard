// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.entitiy.variable;

import lombok.AllArgsConstructor;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.variable.VariableService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.entitiy.AbstractTbEntityService;

@Service
@TbCoreComponent
@AllArgsConstructor
public class DefaultTbVariableService extends AbstractTbEntityService implements TbVariableService {

    private final VariableService variableService;

    @Override
    public Variable save(Variable variable, User user) throws ThingsboardException {
        ActionType actionType = variable.getId() == null ? ActionType.ADDED : ActionType.UPDATED;
        TenantId tenantId = variable.getTenantId();
        try {
            Variable savedVariable = checkNotNull(variableService.saveVariable(tenantId, variable));
            logEntityActionService.logEntityAction(tenantId, savedVariable.getId(), savedVariable, actionType, user);
            return savedVariable;
        } catch (Exception e) {
            logEntityActionService.logEntityAction(tenantId, emptyId(EntityType.VARIABLE), variable, actionType, user, e);
            throw e;
        }
    }

    @Override
    public void delete(Variable variable, User user) {
        ActionType actionType = ActionType.DELETED;
        TenantId tenantId = variable.getTenantId();
        VariableId variableId = variable.getId();
        try {
            variableService.deleteVariable(tenantId, variableId);
            logEntityActionService.logEntityAction(tenantId, variableId, variable, actionType, user, variableId.toString());
        } catch (Exception e) {
            logEntityActionService.logEntityAction(tenantId, emptyId(EntityType.VARIABLE), actionType, user, e, variableId.toString());
            throw e;
        }
    }

}
