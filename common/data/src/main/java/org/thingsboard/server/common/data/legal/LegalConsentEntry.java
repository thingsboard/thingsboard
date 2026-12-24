// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

@Data
public class LegalConsentEntry implements Serializable {

    private static final long serialVersionUID = 4013915951863952578L;

    private LegalAcceptance current;
    private List<LegalAcceptance> history = new ArrayList<>();

}
