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
    @Schema(description = "Title of an additional agreement (plain text)")
    private String title;
    @Schema(description = "Document text (HTML, sanitized on save). Empty to inherit the text from the level above")
    private String text;
    @Schema(description = "Additional agreements only: true - users must accept it, false - hidden from users")
    private Boolean enabled;
    @Schema(description = "Additional agreements defined on this level only: who must accept it")
    private LegalDocumentScope scope;
    @Schema(description = "Additional agreements defined on this level only: display order")
    private Integer order;
    @Schema(description = "Require all users to accept this document again")
    private boolean requireAgain;

}
