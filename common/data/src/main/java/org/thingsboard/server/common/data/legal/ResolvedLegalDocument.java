// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class ResolvedLegalDocument {

    private String key;
    private String title;
    private String source;
    private int revision;
    private String hash;
    private boolean required;
    private LegalDocumentScope scope;
    private String definedBy;

}
