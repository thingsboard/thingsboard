// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@Schema
public class LegalDocumentUpdate {

    @Schema(description = "TERMS_OF_USE, PRIVACY_POLICY or the key of an additional agreement; empty for a new additional agreement")
    private String key;
    @Schema(description = "Title (plain text). Required for an additional agreement; empty for the Terms of Use or Privacy Policy means the translated default title")
    private String title;
    @Schema(description = "Document text (HTML, sanitized on save). Required for an enabled document and for an additional agreement; " +
            "omitting it for a turned-off Terms of Use or Privacy Policy removes the stored text")
    private String text;
    @Schema(description = "true - users must accept the document (it needs text), false - turned off, users do not see it")
    private Boolean enabled;
    @Schema(description = "Additional agreements defined on this level only: display order")
    private Integer order;
    @Schema(description = "Require all users to accept this document again")
    private boolean requireAgain;

}
