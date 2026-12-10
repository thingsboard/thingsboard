// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.settings;

import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;

public interface IpAllowlistSettingsService {

    IpAllowlistSettings getIpAllowlistSettings();

    IpAllowlistSettings saveIpAllowlistSettings(IpAllowlistSettings ipAllowlistSettings);

}
