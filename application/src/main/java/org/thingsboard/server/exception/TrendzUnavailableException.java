// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.exception;

import lombok.Getter;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;

/**
 * Trendz cannot serve a request that depends on it; the UI shows a dedicated dialog for the {@link TrendzUnavailableReason}.
 */
@Getter
public class TrendzUnavailableException extends ThingsboardRuntimeException {

    private final TrendzUnavailableReason reason;
    private final String requiredVersion;

    public TrendzUnavailableException(String message, TrendzUnavailableReason reason, String requiredVersion) {
        super(message, ThingsboardErrorCode.SERVICE_UNAVAILABLE);
        this.reason = reason;
        this.requiredVersion = requiredVersion;
    }

}
