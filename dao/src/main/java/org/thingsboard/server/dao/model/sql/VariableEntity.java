// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.model.sql;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.model.BaseEntity;
import org.thingsboard.server.dao.model.BaseSqlEntity;

import java.util.UUID;

import static org.thingsboard.server.dao.model.ModelConstants.TENANT_ID_COLUMN;
import static org.thingsboard.server.dao.model.ModelConstants.VARIABLE_DESCRIPTION_COLUMN;
import static org.thingsboard.server.dao.model.ModelConstants.VARIABLE_NAME_COLUMN;
import static org.thingsboard.server.dao.model.ModelConstants.VARIABLE_TABLE_NAME;
import static org.thingsboard.server.dao.model.ModelConstants.VARIABLE_VALUE_COLUMN;

@Data
@EqualsAndHashCode(callSuper = true)
@Entity
@Table(name = VARIABLE_TABLE_NAME)
public class VariableEntity extends BaseSqlEntity<Variable> implements BaseEntity<Variable> {

    @Column(name = TENANT_ID_COLUMN)
    private UUID tenantId;

    @Column(name = VARIABLE_NAME_COLUMN)
    private String name;

    @Column(name = VARIABLE_VALUE_COLUMN)
    private String value;

    @Column(name = VARIABLE_DESCRIPTION_COLUMN)
    private String description;

    public VariableEntity() {
        super();
    }

    public VariableEntity(Variable variable) {
        super(variable);
        this.tenantId = variable.getTenantId().getId();
        this.name = variable.getName();
        this.value = variable.getValue();
        this.description = variable.getDescription();
    }

    @Override
    public Variable toData() {
        Variable variable = new Variable(new VariableId(getUuid()));
        variable.setCreatedTime(createdTime);
        variable.setTenantId(TenantId.fromUUID(tenantId));
        variable.setName(name);
        variable.setValue(value);
        variable.setDescription(description);
        return variable;
    }

}
