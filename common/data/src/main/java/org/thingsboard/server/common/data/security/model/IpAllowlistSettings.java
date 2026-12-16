// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.security.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.List;

@Schema
@Data
// rows written by earlier builds also carry provisionedIpAllowlist
@JsonIgnoreProperties(ignoreUnknown = true)
public class IpAllowlistSettings implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    @Schema(description = "CIDR blocks or single IP addresses allowed to log in as SYS_ADMIN. " +
            "Empty or null means no restriction beyond the server-provisioned allowlist, which restricts access on its own when set. Loopback is always allowed regardless of this list.")
    private List<String> ipAllowlist;

}
