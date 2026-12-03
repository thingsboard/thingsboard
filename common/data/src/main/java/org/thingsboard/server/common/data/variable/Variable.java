// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.variable;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.thingsboard.server.common.data.BaseData;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.HasName;
import org.thingsboard.server.common.data.TenantEntity;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.validation.Length;
import org.thingsboard.server.common.data.validation.NoXss;

import java.io.Serial;

/**
 * A tenant-level named plain-text value. Dashboards reference it from widget settings with a
 * {@code ${tbvar:name}} placeholder (see {@link VariablePlaceholders}), and the browser substitutes the value of the
 * current environment. Variables are environment-specific by design, so they are neither exported nor version
 * controlled.
 */
@Schema
@Data
@EqualsAndHashCode(callSuper = true)
public class Variable extends BaseData<VariableId> implements TenantEntity, HasName {

    @Serial
    private static final long serialVersionUID = -2391560824730185712L;

    public static final int MAX_VALUE_LENGTH = 10000;
    public static final int MAX_DESCRIPTION_LENGTH = 1024;

    @Schema(description = "JSON object with Tenant Id. Tenant Id of the variable cannot be changed.", accessMode = Schema.AccessMode.READ_ONLY)
    private TenantId tenantId;

    @NoXss
    @NotBlank
    @Length(fieldName = "name", max = VariablePlaceholders.NAME_MAX_LENGTH)
    @Schema(description = "Variable name. Must start with a lowercase latin letter and contain only lowercase latin letters, " +
            "digits, '.', '_' or '-'. Unique in the scope of the tenant.",
            requiredMode = Schema.RequiredMode.REQUIRED, example = "api.base-url")
    private String name;

    @NotNull
    @Length(fieldName = "value", max = MAX_VALUE_LENGTH)
    @Schema(description = "Variable value (plain text).", requiredMode = Schema.RequiredMode.REQUIRED, example = "https://qa.example.com")
    private String value;

    @NoXss
    @Length(fieldName = "description", max = MAX_DESCRIPTION_LENGTH)
    @Schema(description = "Variable description.", example = "Base URL of the backend API")
    private String description;

    public Variable() {
        super();
    }

    public Variable(VariableId id) {
        super(id);
    }

    public Variable(Variable variable) {
        super(variable);
        this.tenantId = variable.getTenantId();
        this.name = variable.getName();
        this.value = variable.getValue();
        this.description = variable.getDescription();
    }

    @Schema(description = "JSON object with the Variable Id. " +
            "Specify this field to update the Variable. " +
            "Referencing non-existing Variable Id will cause error. " +
            "Omit this field to create new Variable.")
    @Override
    public VariableId getId() {
        return super.getId();
    }

    @Schema(description = "Timestamp of the variable creation, in milliseconds", example = "1609459200000", accessMode = Schema.AccessMode.READ_ONLY)
    @Override
    public long getCreatedTime() {
        return super.getCreatedTime();
    }

    @Override
    public EntityType getEntityType() {
        return EntityType.VARIABLE;
    }

}
