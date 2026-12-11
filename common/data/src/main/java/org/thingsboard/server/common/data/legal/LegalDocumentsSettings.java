// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.legal;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

@Data
@NoArgsConstructor
public class LegalDocumentsSettings implements Serializable {

    private static final long serialVersionUID = -4743396213233625796L;

    public static final String TERMS_OF_USE = "TERMS_OF_USE";
    public static final String PRIVACY_POLICY = "PRIVACY_POLICY";
    public static final Pattern ADDITIONAL_KEY_PATTERN = Pattern.compile("d_[a-z0-9]{16}");

    // lower levels only: null or true - the level's clients accept the documents from above, its own documents are kept unused
    private Boolean useInherited;
    private Map<String, LegalDocumentEntry> documents = new LinkedHashMap<>();

    public static boolean isMainDocument(String key) {
        return TERMS_OF_USE.equals(key) || PRIVACY_POLICY.equals(key);
    }

    public boolean usesOwnDocuments() {
        return Boolean.FALSE.equals(useInherited);
    }

    public static boolean isAdditionalDocument(String key) {
        return key != null && ADDITIONAL_KEY_PATTERN.matcher(key).matches();
    }

}
