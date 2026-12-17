// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "A legal document the user accepted, as it was shown to the user")
public class AcceptedLegalDocument implements Serializable {

    private static final long serialVersionUID = 8768766778310322694L;

    @Schema(description = "Document key")
    private String key;
    @Schema(description = "Document source; not used for sign-up, where the server derives it from the domain")
    private String source;
    @Schema(description = "Document revision")
    private int revision;
    @Schema(description = "Document hash")
    private String hash;

}
