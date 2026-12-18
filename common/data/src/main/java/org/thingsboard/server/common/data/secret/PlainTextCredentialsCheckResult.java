// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.secret;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

/**
 * Result of the last scheduled plain-text credentials check of a tenant (or of the system).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema
public class PlainTextCredentialsCheckResult {

    @Schema(description = "True when the scheduled check is enabled on the server and the tenant has an enabled 'Plain-text credentials' notification rule")
    private boolean active;
    @Schema(description = "Time of the last check, empty when the tenant was not checked yet")
    private Long checkedTs;
    @Schema(description = "Number of credentials saved as plain text found by the last check")
    private int count;
    @Schema(description = "Locations found by the last check, grouped by place. Never includes values")
    private Map<PlainTextCredentialPlace, List<PlainTextCredentialFinding>> findings;

}
