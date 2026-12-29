// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@NoArgsConstructor
public class LegalDocumentEntry implements Serializable {

    private static final long serialVersionUID = 5663130643746410049L;

    private Boolean enabled;
    private Integer order;
    private LegalDocumentContentInfo content;
    private int lastRevision;

}
