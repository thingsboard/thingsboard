// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.exception;

import org.springframework.security.authentication.BadCredentialsException;

// a BadCredentialsException so the client gets the same response as for a wrong password
public class IpNotAllowedException extends BadCredentialsException {

    public IpNotAllowedException(String msg) {
        super(msg);
    }

}
