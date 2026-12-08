// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema
public class LegalDocumentInfo {

    @Schema(description = "TERMS_OF_USE, PRIVACY_POLICY or the key of an additional agreement")
    private String key;
    @Schema(description = "Title of an additional agreement (plain text); empty for the Terms of Use and Privacy Policy")
    private String title;
    @Schema(description = "Level that provides the document text")
    private String source;
    @Schema(description = "Document revision; a new revision requires users to accept the document again")
    private int revision;
    @Schema(description = "Hash of the document text")
    private String hash;
    @Schema(description = "Document text (sanitized HTML), only when a single document is requested")
    private String text;
    @Schema(description = "The user's acceptance of this revision, if any")
    private LegalAcceptance acceptance;

    public static LegalDocumentInfo of(ResolvedLegalDocument document) {
        return LegalDocumentInfo.builder()
                .key(document.getKey())
                .title(document.getTitle())
                .source(document.getSource())
                .revision(document.getRevision())
                .hash(document.getHash())
                .build();
    }

}
