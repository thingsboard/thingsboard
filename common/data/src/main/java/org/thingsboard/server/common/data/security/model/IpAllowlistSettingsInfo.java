// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.security.model;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.io.Serial;
import java.util.List;

@Schema
@Data
@EqualsAndHashCode(callSuper = true)
public class IpAllowlistSettingsInfo extends IpAllowlistSettings {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "CIDR blocks or single IP addresses provisioned via server configuration, " +
            "always allowed to log in as SYS_ADMIN regardless of 'ipAllowlist'. Not editable through the API.",
            accessMode = Schema.AccessMode.READ_ONLY)
    private List<String> provisionedIpAllowlist;

    @Schema(description = "True when the server runs with HTTP_FORWARD_HEADERS_STRATEGY=native, which the IP allowlist does not support: " +
            "a client on a private network can spoof its IP.", accessMode = Schema.AccessMode.READ_ONLY)
    private boolean unsupportedForwardHeadersStrategy;

}
