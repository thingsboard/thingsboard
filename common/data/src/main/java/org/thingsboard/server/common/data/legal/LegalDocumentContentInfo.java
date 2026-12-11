// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class LegalDocumentContentInfo implements Serializable {

    private static final long serialVersionUID = 958067017887672729L;

    private String title;
    private int revision;
    private String hash;
    private long updatedTs;
    private UUID updatedBy;

}
