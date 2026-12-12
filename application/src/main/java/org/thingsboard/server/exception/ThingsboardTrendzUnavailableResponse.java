// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.exception;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;

@Schema
public class ThingsboardTrendzUnavailableResponse extends ThingsboardErrorResponse {

    private final TrendzUnavailableReason trendzUnavailableReason;
    private final String requiredVersion;

    protected ThingsboardTrendzUnavailableResponse(String message, TrendzUnavailableReason trendzUnavailableReason,
                                                   String requiredVersion, HttpStatus status) {
        super(message, ThingsboardErrorCode.SERVICE_UNAVAILABLE, status);
        this.trendzUnavailableReason = trendzUnavailableReason;
        this.requiredVersion = requiredVersion;
    }

    public static ThingsboardTrendzUnavailableResponse of(TrendzUnavailableException exception, HttpStatus status) {
        return new ThingsboardTrendzUnavailableResponse(exception.getMessage(), exception.getReason(), exception.getRequiredVersion(), status);
    }

    @Schema(description = "Why Trendz cannot serve the request", example = "NOT_SYNCED", accessMode = Schema.AccessMode.READ_ONLY)
    public TrendzUnavailableReason getTrendzUnavailableReason() {
        return trendzUnavailableReason;
    }

    @Schema(description = "Minimum Trendz version the request needs", example = "1.17.0", accessMode = Schema.AccessMode.READ_ONLY)
    public String getRequiredVersion() {
        return requiredVersion;
    }

}
