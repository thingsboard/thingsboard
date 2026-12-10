// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.security.model;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema
public record IpAllowlistCallerInfo(
        @Schema(description = "The caller's IP address as the SYS_ADMIN IP allowlist sees it; null when a trusted proxy did not report it.")
        String ip,
        @Schema(description = "True when the request came through a proxy that is not in the trusted proxies list, so 'ip' is the proxy's address.")
        boolean behindUntrustedProxy) {
}
