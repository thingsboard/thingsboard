// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.RoleId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.role.RoleType;
import org.thingsboard.server.dao.role.RoleService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.permission.UserPermissionsService;

import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Migration for version {@code 4.4.2.1}.
 * <p>
 * Rule engine REST API calls now need RULE_ENGINE_CALL or WRITE on the originator. A generic role with excluded
 * permissions expands ALL into every operation of each resource before subtracting the excluded ones, so a role
 * that grants ALL but excludes WRITE would silently gain RULE_ENGINE_CALL, and with it the rule engine calls that
 * excluding WRITE used to deny. This migration keeps such roles as they were: wherever WRITE is excluded on an
 * originator resource (or on ALL), RULE_ENGINE_CALL is excluded too.
 * <p>
 * Only roles whose excluded permissions mention WRITE are read, in keyset-paginated batches, so the work is
 * proportional to those roles and not to the number of tenants. Roles without excluded permissions need nothing:
 * one that grants ALL already had WRITE, and one that lists operations explicitly does not gain new ones.
 * <p>
 * A role that can't be updated, even after one retry, is logged with what an admin can do and skipped: the upgrade is
 * not failed for it, since that would hold back every later patch step on each start. Idempotent: a role that already
 * excludes RULE_ENGINE_CALL wherever it excludes WRITE is left untouched.
 */
@Slf4j
@Component
@TbCoreComponent
public class V4_4_2_1Migration implements Migration {

    // Keyset-paginated: the next batch of roles of a type whose excluded permissions match a pattern, after the cursor
    // id. The type and the pattern are bound from the enums, so renaming a constant fails the build instead of matching
    // nothing.
    static final String ROLES_EXCLUDING_WRITE_SQL = """
            SELECT id, tenant_id, name, excluded_permissions FROM role
            WHERE id > ? AND type = ? AND excluded_permissions LIKE ?
            ORDER BY id LIMIT ?
            """;

    static final int BATCH_SIZE = 1000;
    private static final UUID MIN_UUID = new UUID(0L, 0L);
    private static final String WRITE = Operation.WRITE.name();
    private static final String ALL = Operation.ALL.name();
    private static final String RULE_ENGINE_CALL = Operation.RULE_ENGINE_CALL.name();
    // The quotes keep WRITE_ATTRIBUTES, WRITE_TELEMETRY and similar from matching
    static final String EXCLUDES_WRITE_PATTERN = "%\"" + WRITE + "\"%";

    /**
     * Permission keys under which excluding WRITE used to deny rule engine REST API calls: every resource that can be
     * the originator of {@code /api/rule-engine/...} as of 4.4.2.1, and ALL. Listed explicitly rather than derived from
     * {@link Resource#operationsByResource}: a migration fixes the data of its own version, so a later release that
     * gives RULE_ENGINE_CALL to another resource must not change what this one rewrites; it needs a migration of its own.
     */
    static final Set<Resource> RULE_ENGINE_ORIGINATOR_RESOURCES = Set.of(Resource.ALL,
            Resource.DEVICE, Resource.ASSET, Resource.ENTITY_VIEW, Resource.CUSTOMER, Resource.EDGE,
            Resource.TENANT, Resource.USER, Resource.DEVICE_PROFILE, Resource.ASSET_PROFILE, Resource.AGENT);

    private static final RowMapper<RoleRef> ROLE_REF_MAPPER = (rs, rowNum) -> new RoleRef(
            TenantId.fromUUID((UUID) rs.getObject("tenant_id")), new RoleId((UUID) rs.getObject("id")),
            rs.getString("name"), rs.getString("excluded_permissions"));

    private final JdbcTemplate jdbcTemplate;
    private final RoleService roleService;
    // Absent in install mode (ThingsboardInstallApplication doesn't scan it); the offline upgrade clears all caches anyway
    private final ObjectProvider<UserPermissionsService> userPermissionsService;
    private final int batchSize;

    @Autowired
    public V4_4_2_1Migration(JdbcTemplate jdbcTemplate, RoleService roleService, ObjectProvider<UserPermissionsService> userPermissionsService) {
        this(jdbcTemplate, roleService, userPermissionsService, BATCH_SIZE);
    }

    // Tests use a smaller batch to walk several keyset windows
    V4_4_2_1Migration(JdbcTemplate jdbcTemplate, RoleService roleService, ObjectProvider<UserPermissionsService> userPermissionsService, int batchSize) {
        this.jdbcTemplate = jdbcTemplate;
        this.roleService = roleService;
        this.userPermissionsService = userPermissionsService;
        this.batchSize = batchSize;
    }

    @Override
    public String getVersion() {
        return "4.4.2.1";
    }

    @Override
    public void applyAfterCommit() {
        int checked = 0;
        int updated = 0;
        int failed = 0;
        UUID cursor = MIN_UUID;
        while (true) {
            List<RoleRef> batch = jdbcTemplate.query(ROLES_EXCLUDING_WRITE_SQL, ROLE_REF_MAPPER,
                    cursor, RoleType.GENERIC.name(), EXCLUDES_WRITE_PATTERN, batchSize);
            for (RoleRef ref : batch) {
                try {
                    // Checked on the row first: only a role that needs the change is loaded and saved through the service
                    if (needsRuleEngineCallExcluded(ref) && excludeRuleEngineCallWithRetry(ref)) {
                        updated++;
                    }
                } catch (Exception e) {
                    // Not fatal: the upgrade goes on, and only this role keeps RULE_ENGINE_CALL where it excludes WRITE
                    log.error("[{}] Failed to exclude {} from role [{}] ({}). Its users can call the rule engine REST API "
                                    + "through entities where the role excludes {}; to stop that, add {} to the role's denied operations.",
                            ref.tenantId(), RULE_ENGINE_CALL, ref.name(), ref.roleId(), WRITE, RULE_ENGINE_CALL, e);
                    failed++;
                }
            }
            checked += batch.size();
            if (batch.size() < batchSize) {
                break;
            }
            cursor = batch.get(batch.size() - 1).roleId().getId();
        }
        log.info("Added RULE_ENGINE_CALL to the excluded permissions of {} of {} role(s) that exclude WRITE, {} failed",
                updated, checked, failed);
    }

    private static boolean needsRuleEngineCallExcluded(RoleRef ref) {
        return excludeRuleEngineCallWhereWriteIsExcluded(JacksonUtil.toJsonNode(ref.excludedPermissions()));
    }

    // One retry, on a freshly loaded role: covers the role being edited concurrently (optimistic lock on its version)
    private boolean excludeRuleEngineCallWithRetry(RoleRef ref) throws ThingsboardException {
        try {
            return excludeRuleEngineCall(ref);
        } catch (Exception e) {
            log.warn("[{}] Failed to exclude {} from role [{}] ({}), retrying once: {}",
                    ref.tenantId(), RULE_ENGINE_CALL, ref.name(), ref.roleId(), e.getMessage());
            return excludeRuleEngineCall(ref);
        }
    }

    private boolean excludeRuleEngineCall(RoleRef ref) throws ThingsboardException {
        Role found = roleService.findRoleById(ref.tenantId(), ref.roleId());
        if (found == null || found.getType() != RoleType.GENERIC) {
            return false;
        }
        // A copy: the role service may hand out its cached instance, which must not change if the save fails
        Role role = JacksonUtil.clone(found);
        if (!excludeRuleEngineCallWhereWriteIsExcluded(role.getExcludedPermissions())) {
            return false;
        }
        // Through the service, so the role cache is evicted and the role reaches edges
        Role savedRole = roleService.saveRole(ref.tenantId(), role);
        // saveRole does not evict the merged permissions cached per user; without this the users of the role keep
        // the RULE_ENGINE_CALL they gained until their cache entries expire
        // Only on a running node (no-downtime patch); the offline upgrade flushes every cache (CacheCleanupService)
        UserPermissionsService permissions = userPermissionsService.getIfAvailable();
        if (permissions != null) {
            permissions.onRoleUpdated(savedRole);
        }
        return true;
    }

    /**
     * Wherever WRITE is excluded on an originator resource (or on ALL), excludes RULE_ENGINE_CALL too, in place.
     * A list that already excludes ALL or RULE_ENGINE_CALL is left as it is.
     *
     * @return whether the excluded permissions changed
     */
    static boolean excludeRuleEngineCallWhereWriteIsExcluded(JsonNode excludedPermissions) {
        if (!(excludedPermissions instanceof ObjectNode byResource)) {
            return false;
        }
        boolean changed = false;
        for (Iterator<Map.Entry<String, JsonNode>> it = byResource.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> entry = it.next();
            if (isRuleEngineOriginatorKey(entry.getKey()) && entry.getValue() instanceof ArrayNode operations
                    && contains(operations, WRITE) && !contains(operations, ALL) && !contains(operations, RULE_ENGINE_CALL)) {
                operations.add(RULE_ENGINE_CALL);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean isRuleEngineOriginatorKey(String key) {
        try {
            return RULE_ENGINE_ORIGINATOR_RESOURCES.contains(Resource.valueOf(key));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean contains(ArrayNode operations, String operation) {
        for (JsonNode node : operations) {
            if (operation.equals(node.asText())) {
                return true;
            }
        }
        return false;
    }

    record RoleRef(TenantId tenantId, RoleId roleId, String name, String excludedPermissions) {
    }
}
