// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.settings;

import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;

import java.util.Objects;

import static org.thingsboard.server.common.data.CacheConstants.IP_ALLOWLIST_SETTINGS_CACHE;

@Service
@RequiredArgsConstructor
public class DefaultIpAllowlistSettingsService implements IpAllowlistSettingsService {

    private static final String SETTINGS_KEY = "ipAllowlistSettings";

    private final SystemSettingsStore systemSettingsStore;

    @Cacheable(cacheNames = IP_ALLOWLIST_SETTINGS_CACHE, key = "'" + SETTINGS_KEY + "'")
    @Override
    public IpAllowlistSettings getIpAllowlistSettings() {
        return Objects.requireNonNullElseGet(systemSettingsStore.find(SETTINGS_KEY, IpAllowlistSettings.class), IpAllowlistSettings::new);
    }

    @CacheEvict(cacheNames = IP_ALLOWLIST_SETTINGS_CACHE, key = "'" + SETTINGS_KEY + "'")
    @Override
    public IpAllowlistSettings saveIpAllowlistSettings(IpAllowlistSettings ipAllowlistSettings) {
        return systemSettingsStore.save(SETTINGS_KEY, ipAllowlistSettings, IpAllowlistSettings.class);
    }

}
