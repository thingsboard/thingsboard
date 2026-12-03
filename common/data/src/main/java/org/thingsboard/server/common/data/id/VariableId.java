// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.id;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import org.thingsboard.server.common.data.EntityType;

import java.io.Serial;
import java.util.UUID;

@Schema(allOf = EntityId.class)
public class VariableId extends UUIDBased implements EntityId {

    @Serial
    private static final long serialVersionUID = 5824930127461950113L;

    @JsonCreator
    public VariableId(@JsonProperty("id") UUID id) {
        super(id);
    }

    public static VariableId fromString(String variableId) {
        return new VariableId(UUID.fromString(variableId));
    }

    @Override
    @Schema(requiredMode = Schema.RequiredMode.REQUIRED, accessMode = Schema.AccessMode.READ_ONLY, description = "string", example = "VARIABLE", allowableValues = "VARIABLE")
    public EntityType getEntityType() {
        return EntityType.VARIABLE;
    }

}
