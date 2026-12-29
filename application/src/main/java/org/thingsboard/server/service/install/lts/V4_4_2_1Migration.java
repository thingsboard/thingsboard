// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.notification.NotificationType;
import org.thingsboard.server.dao.notification.DefaultNotifications;
import org.thingsboard.server.dao.notification.NotificationSettingsService;
import org.thingsboard.server.queue.util.TbCoreComponent;

@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class V4_4_2_1Migration implements Migration {

    private final NotificationSettingsService notificationSettingsService;
    private final DefaultNotifications defaultNotifications;

    @Override
    public String getVersion() {
        return "4.4.2.1";
    }

    @Override
    public void apply() {
        createTrendzUpgradeRequestTemplate();
    }

    private void createTrendzUpgradeRequestTemplate() {
        if (notificationSettingsService.isNotificationConfigured(TenantId.SYS_TENANT_ID, NotificationType.TRENDZ_UPGRADE_REQUEST)) {
            log.debug("The Trendz upgrade request notification template already exists");
            return;
        }
        defaultNotifications.create(TenantId.SYS_TENANT_ID, DefaultNotifications.trendzUpgradeRequest);
        log.info("Created the Trendz upgrade request notification template");
    }
}
