// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.transport;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.install.DatabaseSchemaSettingsService;
import org.thingsboard.server.service.install.lts.V4_4_2_1Migration;

import java.util.concurrent.TimeUnit;

/**
 * Lets a tenant gateway reach a device by {@code lastConnectedGateway} only until {@link V4_4_2_1Migration} has turned
 * that history into {@code Created} relations, then turns itself off for good.
 */
@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class LastConnectedGatewayFallback {

    private static final long CHECK_INTERVAL_MS = TimeUnit.MINUTES.toMillis(1);

    private final DatabaseSchemaSettingsService databaseSchemaSettingsService;

    private volatile boolean enabled = true;
    private volatile long nextCheckTs;

    public boolean isEnabled() {
        if (!enabled) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now >= nextCheckTs) {
            nextCheckTs = now + CHECK_INTERVAL_MS;
            try {
                if (databaseSchemaSettingsService.isDbSchemaVersionAtLeast(V4_4_2_1Migration.VERSION)) {
                    enabled = false;
                    log.info("Gateway relations migration {} is complete, gateways no longer reach devices by lastConnectedGateway", V4_4_2_1Migration.VERSION);
                    return false;
                }
                log.warn("Gateway relations migration {} is not complete yet, tenant gateways still reach devices by lastConnectedGateway", V4_4_2_1Migration.VERSION);
            } catch (Exception e) {
                log.warn("Failed to read the database schema version, tenant gateways still reach devices by lastConnectedGateway", e);
            }
        }
        return true;
    }

}
