// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema
public class SignUpLegalDocumentsConfig {

    @Schema(description = "Whether the sign-up page asks to accept legal documents")
    private boolean active;
    @Schema(description = "The Terms of Use and Privacy Policy of the sign-up page")
    private List<SignUpLegalDocument> documents;

}
