// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.ArrayList;
import java.util.List;

@Data
@NoArgsConstructor
@Schema
public class LegalDocumentsUpdateRequest {

    @Schema(description = "Tenant and customer levels: true or empty - the level's clients accept the documents from the level above " +
            "and the documents of this level are kept unused; false - the level's clients accept the documents of this level only")
    private Boolean useInherited;

    @Schema(description = "Documents configured on this level. Documents left out are reset (Terms of Use, Privacy Policy) or removed (additional agreements)")
    private List<LegalDocumentUpdate> documents = new ArrayList<>();

}
