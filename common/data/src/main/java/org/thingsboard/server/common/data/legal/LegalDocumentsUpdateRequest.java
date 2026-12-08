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

    @Schema(description = "Require users of this level's clients to accept the Terms of Use and Privacy Policy")
    private boolean enabled;
    @Schema(description = "Documents configured on this level. Documents left out are reset (Terms of Use, Privacy Policy) or removed (additional agreements)")
    private List<LegalDocumentUpdate> documents = new ArrayList<>();

}
