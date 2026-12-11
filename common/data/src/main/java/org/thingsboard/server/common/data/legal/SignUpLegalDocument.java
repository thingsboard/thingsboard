// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema
public class SignUpLegalDocument {

    @Schema(description = "TERMS_OF_USE or PRIVACY_POLICY")
    private String key;
    @Schema(description = "The Legal documents version the sign-up page uses without a sign-up version; source is SYSTEM or TENANT_<id>")
    private ResolvedLegalDocument document;
    @Schema(description = "The sign-up version, if the tenant customized the document for the sign-up page")
    private LegalDocumentContentInfo signUp;

}
