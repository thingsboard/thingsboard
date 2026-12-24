// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

@Data
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_EMPTY)
@Schema
public class LegalSignUpSettings implements Serializable {

    private static final long serialVersionUID = -6202539193915718540L;

    public static final String WEB_CHANNEL = "WEB";

    @Schema(description = "Tenant level: the sign-up versions of the Terms of Use and Privacy Policy, by document key")
    private Map<String, LegalDocumentEntry> documents;
    @Schema(description = "Customer level: the sign-up channel the customer was created through")
    private String channel;

    public static LegalSignUpSettings ofChannel(String channel) {
        LegalSignUpSettings settings = new LegalSignUpSettings();
        settings.setChannel(channel);
        return settings;
    }

    public Map<String, LegalDocumentEntry> getDocuments() {
        if (documents == null) {
            documents = new LinkedHashMap<>();
        }
        return documents;
    }

}
