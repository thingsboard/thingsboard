// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.solutions.data.solution;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import org.thingsboard.server.common.data.id.EntityId;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Schema
@Data
public class SolutionInstallResponse extends TenantSolutionTemplateInstructions {
    @Schema(description = "Indicates that template was installed successfully")
    private boolean success;

    @Schema(description = "List of entity IDs created during solution installation")
    private List<EntityId> createdEntityIds = new ArrayList<>();
    @Schema(description = "What keys to delete during template uninstall")
    private List<String> tenantTelemetryKeys;
    @Schema(description = "What attributes to delete during template uninstall")
    private List<String> tenantAttributeKeys;
    @Schema(description = "Id of the installed solution")
    private String solutionId;
    @Schema(description = "Whether Trendz entities were installed with the solution and must be removed during template uninstall")
    private boolean hasTrendzEntities;

    public SolutionInstallResponse(TenantSolutionTemplateInstructions instructions, boolean success, List<EntityId> createdEntityIds) {
        this(instructions, success, createdEntityIds, Collections.emptyList(), Collections.emptyList(), null, false);
    }

    public SolutionInstallResponse(TenantSolutionTemplateInstructions instructions, boolean success, List<EntityId> createdEntityIds,
                                   List<String> tenantTelemetryKeys,  List<String> tenantAttributeKeys, String solutionId, boolean hasTrendzEntities) {
        super(instructions);
        this.success = success;
        this.createdEntityIds = createdEntityIds != null ? createdEntityIds : new ArrayList<>();
        this.tenantTelemetryKeys = tenantTelemetryKeys;
        this.tenantAttributeKeys = tenantAttributeKeys;
        this.solutionId = solutionId;
        this.hasTrendzEntities = hasTrendzEntities;
    }

    public SolutionInstallResponse() {
        super();
    }
}
