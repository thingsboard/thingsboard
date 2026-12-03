// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.service.validator;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.common.data.variable.VariablePlaceholders;
import org.thingsboard.server.dao.service.DataValidator;
import org.thingsboard.server.dao.variable.VariableDao;
import org.thingsboard.server.exception.DataValidationException;

@Component
@RequiredArgsConstructor
public class VariableDataValidator extends DataValidator<Variable> {

    private final VariableDao variableDao;

    @Override
    protected void validateDataImpl(TenantId tenantId, Variable variable) {
        if (tenantId == null || tenantId.isNullUid()) {
            throw new DataValidationException("Variable should be assigned to tenant!");
        }
        if (!VariablePlaceholders.isValidName(variable.getName())) {
            throw new DataValidationException("Variable name is invalid. It must start with a lowercase latin letter " +
                    "and contain only lowercase latin letters, digits, '.', '_' or '-' (up to " + VariablePlaceholders.NAME_MAX_LENGTH + " characters).");
        }
        Variable existing = variableDao.findByTenantIdAndName(tenantId, variable.getName());
        if (existing != null && !existing.getId().equals(variable.getId())) {
            throw new DataValidationException("Variable with such name already exists!");
        }
    }

    @Override
    protected Variable validateUpdate(TenantId tenantId, Variable variable) {
        Variable old = variableDao.findById(tenantId, variable.getId().getId());
        if (old == null) {
            throw new DataValidationException("Can't update non existing variable!");
        }
        if (!old.getTenantId().equals(variable.getTenantId())) {
            throw new DataValidationException("Can't update variable of another tenant!");
        }
        if (!old.getName().equals(variable.getName())) {
            // Dashboards reference the variable by name, so a rename would silently break every placeholder.
            throw new DataValidationException("Variable name can't be changed!");
        }
        return old;
    }

}
