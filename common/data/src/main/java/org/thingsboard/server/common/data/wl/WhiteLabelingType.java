// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.wl;

public enum WhiteLabelingType {
    LOGIN,
    GENERAL,
    MAIL_TEMPLATES,
    SELF_REGISTRATION,
    TERMS_OF_USE,
    PRIVACY_POLICY,
    LEGAL_DOCUMENTS,
    LEGAL_DOCUMENTS_TEXT,
    LEGAL_DOCUMENTS_SIGN_UP,
    LEGAL_DOCUMENTS_SIGN_UP_TEXT;

    public boolean isLegalDocuments() {
        return this == LEGAL_DOCUMENTS || this == LEGAL_DOCUMENTS_TEXT || this == LEGAL_DOCUMENTS_SIGN_UP || this == LEGAL_DOCUMENTS_SIGN_UP_TEXT;
    }
}
