// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.page.PageDataIterable;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.install.update.EdgeProfileMigrationService;

/**
 * Migration for version {@code 4.4.2.1}: its {@code data/upgrade/lts/4.4.2.1/schema_update.sql} creates the
 * {@code edge_profile} table and links {@code edge} to it, then {@link #applyAfterCommit()} backfills the edge profiles.
 * <p>
 * Edge profiles need a slot above every released version: {@link Version#isInRange} is exclusive at the lower bound,
 * so an installation already on 4.4.1 or 4.4.2 would never pick up a change added to {@code 4.4.1.0} or {@code 4.4.2.0}.
 */
@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class V4_4_2_1Migration implements Migration {

    private static final int TENANT_PAGE_SIZE = 1000;

    private final TenantService tenantService;
    private final EdgeProfileMigrationService edgeProfileMigrationService;

    @Override
    public String getVersion() {
        return "4.4.2.1";
    }

    @Override
    public void applyAfterCommit() {
        migrateEdgeProfiles();
    }

    // rides the LTS migration: the release backfill list is cleaned each release and the no-downtime path applies LTS migrations only
    private void migrateEdgeProfiles() {
        int processed = 0;
        int failed = 0;
        for (TenantId tenantId : new PageDataIterable<>(tenantService::findTenantsIds, TENANT_PAGE_SIZE)) {
            try {
                edgeProfileMigrationService.ensureEdgeProfiles(tenantId);
            } catch (Exception e) {
                failed++;
                log.error("[{}] Edge profile migration failed for tenant", tenantId, e);
            }
            processed++;
        }
        log.info("Edge profile migration processed {} tenant(s), {} failed", processed, failed);
        if (failed > 0) {
            throw new IllegalStateException("Edge profile migration failed for " + failed + " of " + processed + " tenant(s); it will be retried on the next startup");
        }
    }

}
