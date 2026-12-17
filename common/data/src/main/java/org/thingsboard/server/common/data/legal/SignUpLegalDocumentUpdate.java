// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@Schema
public class SignUpLegalDocumentUpdate {

    @Schema(description = "TERMS_OF_USE or PRIVACY_POLICY", requiredMode = Schema.RequiredMode.REQUIRED)
    private String key;
    @Schema(description = "Own title of the sign-up version; empty keeps the title of the Legal documents version")
    private String title;
    @Schema(description = "Text of the sign-up version (HTML, sanitized on save)")
    private String text;
    @Schema(description = "Start a new revision, so that users accept the sign-up version again")
    private boolean requireAgain;
    @Schema(description = "Remove the sign-up version: the sign-up page uses the Legal documents version again")
    private boolean reset;

}
