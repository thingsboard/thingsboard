// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema
public class LegalDocumentsInfo {

    @Schema(description = "Whether users must accept legal documents")
    private boolean active;
    @Schema(description = "Application title the documents are rendered with")
    private String appTitle;
    @Schema(description = "Documents to accept, in display order")
    private List<LegalDocumentInfo> documents;

    public static LegalDocumentsInfo inactive() {
        return new LegalDocumentsInfo(false, null, List.of());
    }

}
