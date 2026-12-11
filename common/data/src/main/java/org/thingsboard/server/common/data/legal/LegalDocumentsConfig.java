// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Schema
public class LegalDocumentsConfig {

    @Schema(description = "Legal documents configured on this level")
    private LegalDocumentsSettings settings;
    @Schema(description = "Texts of the documents configured on this level, by document key")
    private Map<String, String> texts;
    @Schema(description = "Documents this level inherits from the levels above")
    private ResolvedLegalDocuments inherited;

}
