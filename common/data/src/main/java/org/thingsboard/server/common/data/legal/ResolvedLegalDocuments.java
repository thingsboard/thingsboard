// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class ResolvedLegalDocuments {

    private boolean enabled;
    private List<ResolvedLegalDocument> documents;

    public static ResolvedLegalDocuments none() {
        return new ResolvedLegalDocuments(false, List.of());
    }

    @JsonIgnore
    public List<ResolvedLegalDocument> getRequiredDocuments() {
        return documents.stream().filter(ResolvedLegalDocument::isRequired).toList();
    }

}
