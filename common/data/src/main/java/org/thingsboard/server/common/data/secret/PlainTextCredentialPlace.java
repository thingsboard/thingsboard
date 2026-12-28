// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.common.data.secret;

import lombok.Getter;

/**
 * Places that support Secret storage references and are checked for credentials saved as plain text.
 */
@Getter
public enum PlainTextCredentialPlace {

    RULE_NODE("Rule node"),
    INTEGRATION("Integration"),
    AI_MODEL("AI model"),
    OAUTH2_CLIENT("OAuth 2.0 client"),
    MAIL_SETTINGS("Mail server settings"),
    SMS_SETTINGS("SMS provider settings"),
    NOTIFICATION_SETTINGS("Notification delivery settings"),
    VERSION_CONTROL_SETTINGS("Repository settings");

    private final String label;

    PlainTextCredentialPlace(String label) {
        this.label = label;
    }

}
