// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.secret;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serial;
import java.io.Serializable;
import java.util.UUID;

/**
 * Location of a credential saved as plain text. Never carries the value itself.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema
public class PlainTextCredentialFinding implements Serializable {

    @Serial
    private static final long serialVersionUID = 4630192746130475815L;

    @Schema(description = "Place where the credential is stored")
    private PlainTextCredentialPlace place;
    @Schema(description = "Id of the entity that owns the field: rule chain for rule nodes, integration, AI model, OAuth 2.0 client. Empty for settings")
    private UUID entityId;
    @Schema(description = "Name of the entity that owns the field: rule chain name for rule nodes. Empty for settings")
    private String entityName;
    @Schema(description = "Rule node id, for rule nodes only")
    private UUID ruleNodeId;
    @Schema(description = "Rule node name, for rule nodes only")
    private String ruleNodeName;
    @Schema(description = "JSON path of the field inside the configuration, e.g. $.credentials.password")
    private String path;

    public String toShortString() {
        StringBuilder sb = new StringBuilder(place.getLabel());
        if (ruleNodeName != null) {
            sb.append(" '").append(ruleNodeName).append("'");
            if (entityName != null) {
                sb.append(" in '").append(entityName).append("'");
            }
        } else if (entityName != null) {
            sb.append(" '").append(entityName).append("'");
        }
        return sb.toString();
    }

    @Schema(description = "True for an Edge rule chain or an Edge integration template")
    private boolean edgeTemplate;

}
