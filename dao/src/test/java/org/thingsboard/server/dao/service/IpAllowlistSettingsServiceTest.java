// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.service;

import org.junit.After;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DaoSqlTest
public class IpAllowlistSettingsServiceTest extends AbstractServiceTest {

    @Autowired
    private IpAllowlistSettingsService ipAllowlistSettingsService;

    @After
    public void after() {
        save(List.of());
    }

    @Test
    public void saveEvictsTheCachedSettings() {
        assertThat(ipAllowlistSettingsService.getIpAllowlistSettings().getIpAllowlist()).isNullOrEmpty();
        save(List.of("198.51.100.0/24"));
        assertThat(ipAllowlistSettingsService.getIpAllowlistSettings().getIpAllowlist()).containsExactly("198.51.100.0/24");
        save(List.of("203.0.113.0/24"));
        assertThat(ipAllowlistSettingsService.getIpAllowlistSettings().getIpAllowlist()).containsExactly("203.0.113.0/24");
    }

    private void save(List<String> ipAllowlist) {
        IpAllowlistSettings settings = new IpAllowlistSettings();
        settings.setIpAllowlist(ipAllowlist);
        ipAllowlistSettingsService.saveIpAllowlistSettings(settings);
    }

}
