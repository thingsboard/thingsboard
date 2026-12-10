// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class LegalAcceptance implements Serializable {

    private static final long serialVersionUID = -2493824712376977340L;

    private String source;
    private int revision;
    private String hash;
    private long acceptedTs;
    private String title;
    private String appTitle;
    private LegalConsentChannel channel;

}
