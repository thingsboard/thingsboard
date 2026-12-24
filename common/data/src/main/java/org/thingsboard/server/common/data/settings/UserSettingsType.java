// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.common.data.settings;

import lombok.Getter;

public enum UserSettingsType {

    GENERAL,
    VISITED_DASHBOARDS(true),
    QUICK_LINKS,
    DOC_LINKS,
    DASHBOARDS,
    GETTING_STARTED,
    NOTIFICATIONS,
    MOBILE(true),
    LEGAL_CONSENT(true);

    @Getter
    private final boolean reserved;

    UserSettingsType() {
        this.reserved = false;
    }

    UserSettingsType(boolean reserved) {
        this.reserved = reserved;
    }
}
