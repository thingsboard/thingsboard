// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.exception;

import lombok.Getter;
import org.springframework.security.authentication.BadCredentialsException;

// a BadCredentialsException, so unless revealReason is set the client gets the same answer as for a wrong password
@Getter
public class IpNotAllowedException extends BadCredentialsException {

    public static final String MESSAGE = "Access for system administrators is not allowed from your IP address";

    private final boolean revealReason;

    public IpNotAllowedException(boolean revealReason) {
        super(MESSAGE);
        this.revealReason = revealReason;
    }

}
