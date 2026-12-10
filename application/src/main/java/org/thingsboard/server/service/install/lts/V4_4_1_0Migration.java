// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.page.PageDataIterable;
import org.thingsboard.server.common.data.pat.ApiKey;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.pat.ApiKeyService;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.install.update.EdgeProfileMigrationService;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.thingsboard.server.dao.trendz.TrendzSyncService.TRENDZ_API_KEY_DESCRIPTION;

/**
 * Migration for version {@code 4.4.1.0}.
 * <p>
 * {@link MigrationService} selects migrations from the injected {@link Migration} beans, not from the on-disk
 * {@code data/upgrade/lts/<version>/} directories, so this bean is what makes the runner discover version
 * {@code 4.4.1.0} and execute its {@code data/upgrade/lts/4.4.1.0/schema_update.sql}, which creates the
 * {@code edge_profile} table and links {@code edge} to it. {@link #applyAfterCommit()} then backfills the edge profiles.
 * <p>
 * Both changes need a slot of their own rather than {@code 4.4.0.0}: that version is already released, and
 * {@link Version#isInRange} is exclusive at the lower bound, so an installation already on {@code 4.4.0.0}
 * would never pick up a change added there. Edge profiles ship in 4.4.1 only: an installation upgraded to 4.4.0
 * must not gain the table or the profiles, and must still pick both up when it later moves to 4.4.1.
 * <p>
 * The dir/bean consistency (both ways) is guarded by a test in {@code MigrationIntegrationTest}.
 */
@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class V4_4_1_0Migration implements Migration {

    private static final int TENANT_PAGE_SIZE = 1000;

    private final ApiKeyService apiKeyService;
    private final TenantService tenantService;
    private final EdgeProfileMigrationService edgeProfileMigrationService;

    @Override
    public String getVersion() {
        return "4.4.1.0";
    }

    // Steps must be idempotent: a crash before the version is recorded re-runs them
    @Override
    public void apply() {
        grantAiModelOperationsToTrendzApiKey();
    }

    // Mirrors the AI_MODEL entries of DefaultTrendzSyncService.buildTrendzPermissions() for keys created before this version
    private void grantAiModelOperationsToTrendzApiKey() {
        Map<Authority, Set<Operation>> aiModelOperationsByAuthority = Map.of(
                Authority.TENANT_ADMIN, EnumSet.of(Operation.READ, Operation.INVOKE),
                Authority.CUSTOMER_USER, EnumSet.of(Operation.INVOKE));

        ApiKey trendzApiKey = apiKeyService.findInternalApiKeyByDescription(TenantId.SYS_TENANT_ID, TRENDZ_API_KEY_DESCRIPTION);
        if (trendzApiKey == null || trendzApiKey.getPermissions() == null
            || trendzApiKey.getPermissions().getOperationsByResource() == null) {
            log.debug("No internal Trendz API key with stored permissions, nothing to grant");
            return;
        }

        Map<Authority, Map<Resource, Set<Operation>>> byAuthority =
                new HashMap<>(trendzApiKey.getPermissions().getOperationsByResource());
        boolean changed = false;

        for (var entry : aiModelOperationsByAuthority.entrySet()) {
            Authority authority = entry.getKey();
            Set<Operation> aiModelOperations = entry.getValue();
            Map<Resource, Set<Operation>> byResource = byAuthority.get(authority);
            if (byResource == null) {
                continue;
            }
            Map<Resource, Set<Operation>> updatedByResource = new HashMap<>(byResource);
            Set<Operation> operations = updatedByResource.get(Resource.AI_MODEL);
            if (operations != null && operations.containsAll(aiModelOperations)) {
                continue;
            }
            Set<Operation> updated = EnumSet.copyOf(aiModelOperations);
            if (operations != null) {
                updated.addAll(operations);
            }
            updatedByResource.put(Resource.AI_MODEL, updated);
            changed = true;
            byAuthority.put(authority, updatedByResource);
        }

        if (!changed) {
            log.debug("Internal Trendz API key already grants {} on {}", aiModelOperationsByAuthority, Resource.AI_MODEL);
            return;
        }

        trendzApiKey.getPermissions().setOperationsByResource(byAuthority);
        // Keeps the key's value and evicts the cached permissions
        apiKeyService.saveApiKey(TenantId.SYS_TENANT_ID, trendzApiKey);
        log.info("Granted {} on {} to the internal Trendz API key", aiModelOperationsByAuthority, Resource.AI_MODEL);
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
