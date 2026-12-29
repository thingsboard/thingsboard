// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.settings;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.server.common.data.id.TenantId;

// a typed settings object stored as JSON in the system tenant's AdminSettings under one key
@Component
@RequiredArgsConstructor
public class SystemSettingsStore {

    private final AdminSettingsService adminSettingsService;

    public <T> T find(String key, Class<T> type) {
        AdminSettings adminSettings = adminSettingsService.findAdminSettingsByKey(TenantId.SYS_TENANT_ID, key);
        return adminSettings != null ? convert(adminSettings, type) : null;
    }

    public <T> T save(String key, T settings, Class<T> type) {
        AdminSettings adminSettings = adminSettingsService.findAdminSettingsByKey(TenantId.SYS_TENANT_ID, key);
        if (adminSettings == null) {
            adminSettings = new AdminSettings();
            adminSettings.setTenantId(TenantId.SYS_TENANT_ID);
            adminSettings.setKey(key);
        }
        adminSettings.setJsonValue(JacksonUtil.valueToTree(settings));
        return convert(adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, adminSettings), type);
    }

    private static <T> T convert(AdminSettings adminSettings, Class<T> type) {
        try {
            return JacksonUtil.convertValue(adminSettings.getJsonValue(), type);
        } catch (Exception e) {
            throw new RuntimeException("Failed to load " + adminSettings.getKey() + "!", e);
        }
    }

}
