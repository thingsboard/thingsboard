// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * TB AI refused the channel handshake with 401 or 403; the reason phrase is shown to the user.
 */
@Getter
public class TbAiChannelRejectedException extends RuntimeException {

    private final HttpStatus status;

    public TbAiChannelRejectedException(HttpStatus status) {
        super(status.getReasonPhrase());
        this.status = status;
    }

}
