// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.security.auth.rest;

import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import org.thingsboard.server.service.security.system.RequestSource;
import ua_parser.Client;
import ua_parser.Parser;

import java.io.Serializable;

@Data
public class RestAuthenticationDetails implements Serializable {

    // audit address, following the configured forwarded-headers strategy; the SYS_ADMIN allowlist resolves requestSource instead
    private final String clientAddress;
    private final Client userAgent;
    private final RequestSource requestSource;

    public RestAuthenticationDetails(HttpServletRequest request) {
        this.clientAddress = request.getRemoteAddr();
        this.userAgent = getUserAgent(request);
        this.requestSource = RequestSource.of(request);
    }

    private static Client getUserAgent(HttpServletRequest request) {
        Parser uaParser = new Parser();
        return uaParser.parse(request.getHeader("User-Agent"));
    }

}
