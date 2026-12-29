// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.service;

import org.junit.After;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.dao.settings.SystemSettingsStore;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DaoSqlTest
public class SystemSettingsStoreTest extends AbstractServiceTest {

    private static final String KEY = "systemSettingsStoreTest";

    @Autowired
    private SystemSettingsStore systemSettingsStore;
    @Autowired
    private AdminSettingsService adminSettingsService;

    @After
    public void after() {
        adminSettingsService.deleteAdminSettingsByTenantIdAndKey(TenantId.SYS_TENANT_ID, KEY);
    }

    @Test
    public void ipAllowlistRowWithUnknownFields_stillLoads() {
        AdminSettings row = new AdminSettings();
        row.setTenantId(TenantId.SYS_TENANT_ID);
        row.setKey(KEY);
        row.setJsonValue(JacksonUtil.toJsonNode("{\"ipAllowlist\":[\"198.51.100.0/24\"],\"provisionedIpAllowlist\":null}"));
        adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, row);
        assertThat(systemSettingsStore.find(KEY, IpAllowlistSettings.class).getIpAllowlist()).containsExactly("198.51.100.0/24");
    }

    @Test
    public void missingKey_isNull() {
        assertThat(systemSettingsStore.find(KEY, IpAllowlistSettings.class)).isNull();
    }

    @Test
    public void firstSaveCreates_andLaterSaveUpdatesTheSameRow() {
        assertThat(systemSettingsStore.save(KEY, settings("203.0.113.0/24"), IpAllowlistSettings.class).getIpAllowlist())
                .containsExactly("203.0.113.0/24");
        AdminSettings created = adminSettingsService.findAdminSettingsByKey(TenantId.SYS_TENANT_ID, KEY);

        systemSettingsStore.save(KEY, settings("198.51.100.7"), IpAllowlistSettings.class);

        assertThat(adminSettingsService.findAdminSettingsByKey(TenantId.SYS_TENANT_ID, KEY).getId()).isEqualTo(created.getId());
        assertThat(systemSettingsStore.find(KEY, IpAllowlistSettings.class).getIpAllowlist()).containsExactly("198.51.100.7");
    }

    @Test
    public void unconvertibleValue_failsNamingTheKey() {
        AdminSettings broken = new AdminSettings();
        broken.setTenantId(TenantId.SYS_TENANT_ID);
        broken.setKey(KEY);
        broken.setJsonValue(JacksonUtil.toJsonNode("{\"ipAllowlist\": {\"not\": \"a list\"}}"));
        adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, broken);

        assertThatThrownBy(() -> systemSettingsStore.find(KEY, IpAllowlistSettings.class))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining(KEY);
    }

    private static IpAllowlistSettings settings(String... entries) {
        IpAllowlistSettings settings = new IpAllowlistSettings();
        settings.setIpAllowlist(List.of(entries));
        return settings;
    }

}
