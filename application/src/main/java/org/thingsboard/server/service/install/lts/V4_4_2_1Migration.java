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

import java.util.ArrayList;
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
 * Alarms can now be read with READ_BY_ORIGINATOR, which returns only the alarms whose originator the user can read. For
 * the same reason a role that grants ALL but excludes READ on ALARM, which reads no alarms today, would gain
 * READ_BY_ORIGINATOR: wherever READ is excluded on ALARM (or on ALL), READ_BY_ORIGINATOR is excluded too.
 * <p>
 * Only roles whose excluded permissions mention WRITE or READ are read, in keyset-paginated batches, so the work is
 * proportional to those roles and not to the number of tenants. Roles without excluded permissions need nothing:
 * one that grants ALL already had WRITE and READ, and one that lists operations explicitly does not gain new ones.
 * <p>
 * A role that can't be updated, even after one retry, is logged with what an admin can do and skipped: the upgrade is
 * not failed for it, since that would hold back every later patch step on each start. Idempotent: a role that already
 * excludes RULE_ENGINE_CALL wherever it excludes WRITE, and READ_BY_ORIGINATOR wherever it excludes READ on alarms, is
 * left untouched.
 */
@Slf4j
@Component
@TbCoreComponent
public class V4_4_2_1Migration implements Migration {

    // Keyset-paginated: the next batch of roles of a type whose excluded permissions match a pattern, after the cursor
    // id. The type and the pattern are bound from the enums, so renaming a constant fails the build instead of matching
    // nothing.
    static final String ROLES_EXCLUDING_WRITE_OR_READ_SQL = """
            SELECT id, tenant_id, name, excluded_permissions FROM role
            WHERE id > ? AND type = ? AND (excluded_permissions LIKE ? OR excluded_permissions LIKE ?)
            ORDER BY id LIMIT ?
            """;

    static final int BATCH_SIZE = 1000;
    private static final UUID MIN_UUID = new UUID(0L, 0L);
    private static final String WRITE = Operation.WRITE.name();
    private static final String ALL = Operation.ALL.name();
    private static final String RULE_ENGINE_CALL = Operation.RULE_ENGINE_CALL.name();
    private static final String READ = Operation.READ.name();
    private static final String READ_BY_ORIGINATOR = Operation.READ_BY_ORIGINATOR.name();
    // The quotes keep WRITE_ATTRIBUTES, READ_TELEMETRY and similar from matching
    static final String EXCLUDES_WRITE_PATTERN = "%\"" + WRITE + "\"%";
    static final String EXCLUDES_READ_PATTERN = "%\"" + READ + "\"%";

    // Permission keys under which excluding READ used to deny reading alarms. Listed explicitly, see RULE_ENGINE_ORIGINATOR_RESOURCES
    static final Set<Resource> ALARM_READ_RESOURCES = Set.of(Resource.ALL, Resource.ALARM);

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
            List<RoleRef> batch = jdbcTemplate.query(ROLES_EXCLUDING_WRITE_OR_READ_SQL, ROLE_REF_MAPPER,
                    cursor, RoleType.GENERIC.name(), EXCLUDES_WRITE_PATTERN, EXCLUDES_READ_PATTERN, batchSize);
            for (RoleRef ref : batch) {
                try {
                    // Checked on the row first: only a role that needs the change is loaded and saved through the service
                    if (needsNewOperationsExcluded(ref) && excludeNewOperationsWithRetry(ref)) {
                        updated++;
                    }
                } catch (Exception e) {
                    // Not fatal: the upgrade goes on, and only this role keeps the new operations where it excludes the old ones
                    log.error("[{}] Failed to update role [{}] ({}): {}.", ref.tenantId(), ref.name(), ref.roleId(), missingExclusions(ref), e);
                    failed++;
                }
            }
            checked += batch.size();
            if (batch.size() < batchSize) {
                break;
            }
            cursor = batch.get(batch.size() - 1).roleId().getId();
        }
        log.info("Added RULE_ENGINE_CALL and READ_BY_ORIGINATOR to the excluded permissions of {} of {} role(s) that exclude WRITE or READ, {} failed",
                updated, checked, failed);
    }

    // What a role that could not be updated still allows, and what an admin can deny instead: only the operations the
    // role needed excluded
    private static String missingExclusions(RoleRef ref) {
        List<String> missing = new ArrayList<>();
        try {
            if (excludeRuleEngineCallWhereWriteIsExcluded(JacksonUtil.toJsonNode(ref.excludedPermissions()))) {
                missing.add("its users can call the rule engine REST API through entities where it excludes " + WRITE
                        + "; to stop that, add " + RULE_ENGINE_CALL + " to its denied operations");
            }
            if (excludeReadByOriginatorWhereReadIsExcluded(JacksonUtil.toJsonNode(ref.excludedPermissions()))) {
                missing.add("its users can read the alarms of originators they can read where it excludes " + READ
                        + " on alarms; to stop that, add " + READ_BY_ORIGINATOR + " to its denied operations");
            }
        } catch (Exception e) {
            // The excluded permissions don't parse: name both
            return "add " + RULE_ENGINE_CALL + " and " + READ_BY_ORIGINATOR + " to its denied operations wherever it excludes "
                    + WRITE + " or " + READ;
        }
        return String.join("; ", missing);
    }

    private static boolean needsNewOperationsExcluded(RoleRef ref) {
        return excludeNewOperations(JacksonUtil.toJsonNode(ref.excludedPermissions()));
    }

    // One retry, on a freshly loaded role: covers the role being edited concurrently (optimistic lock on its version)
    private boolean excludeNewOperationsWithRetry(RoleRef ref) throws ThingsboardException {
        try {
            return excludeNewOperations(ref);
        } catch (Exception e) {
            log.warn("[{}] Failed to exclude {} and {} from role [{}] ({}), retrying once: {}",
                    ref.tenantId(), RULE_ENGINE_CALL, READ_BY_ORIGINATOR, ref.name(), ref.roleId(), e.getMessage());
            return excludeNewOperations(ref);
        }
    }

    private boolean excludeNewOperations(RoleRef ref) throws ThingsboardException {
        Role found = roleService.findRoleById(ref.tenantId(), ref.roleId());
        if (found == null || found.getType() != RoleType.GENERIC) {
            return false;
        }
        // A copy: the role service may hand out its cached instance, which must not change if the save fails
        Role role = JacksonUtil.clone(found);
        if (!excludeNewOperations(role.getExcludedPermissions())) {
            return false;
        }
        // Through the service, so the role cache is evicted and the role reaches edges
        Role savedRole = roleService.saveRole(ref.tenantId(), role);
        // saveRole does not evict the merged permissions cached per user; without this the users of the role keep
        // the operations they gained until their cache entries expire
        // Only on a running node (no-downtime patch); the offline upgrade flushes every cache (CacheCleanupService)
        UserPermissionsService permissions = userPermissionsService.getIfAvailable();
        if (permissions != null) {
            permissions.onRoleUpdated(savedRole);
        }
        return true;
    }

    /**
     * Excludes both operations this version adds where the role excludes the operation they extend, in place.
     *
     * @return whether the excluded permissions changed
     */
    static boolean excludeNewOperations(JsonNode excludedPermissions) {
        boolean ruleEngineCall = excludeRuleEngineCallWhereWriteIsExcluded(excludedPermissions);
        boolean readByOriginator = excludeReadByOriginatorWhereReadIsExcluded(excludedPermissions);
        return ruleEngineCall || readByOriginator;
    }

    /**
     * Wherever READ is excluded on ALARM (or on ALL), excludes READ_BY_ORIGINATOR too, in place.
     * A list that already excludes ALL or READ_BY_ORIGINATOR is left as it is.
     *
     * @return whether the excluded permissions changed
     */
    static boolean excludeReadByOriginatorWhereReadIsExcluded(JsonNode excludedPermissions) {
        return excludeWhereExcluded(excludedPermissions, ALARM_READ_RESOURCES, READ, READ_BY_ORIGINATOR);
    }

    /**
     * Wherever WRITE is excluded on an originator resource (or on ALL), excludes RULE_ENGINE_CALL too, in place.
     * A list that already excludes ALL or RULE_ENGINE_CALL is left as it is.
     *
     * @return whether the excluded permissions changed
     */
    static boolean excludeRuleEngineCallWhereWriteIsExcluded(JsonNode excludedPermissions) {
        return excludeWhereExcluded(excludedPermissions, RULE_ENGINE_ORIGINATOR_RESOURCES, WRITE, RULE_ENGINE_CALL);
    }

    // Under each of the keys, where the operation is excluded (and neither ALL nor the new operation is), excludes the new operation too
    private static boolean excludeWhereExcluded(JsonNode excludedPermissions, Set<Resource> keys, String operation, String newOperation) {
        if (!(excludedPermissions instanceof ObjectNode byResource)) {
            return false;
        }
        boolean changed = false;
        for (Iterator<Map.Entry<String, JsonNode>> it = byResource.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> entry = it.next();
            if (isKey(keys, entry.getKey()) && entry.getValue() instanceof ArrayNode operations
                    && contains(operations, operation) && !contains(operations, ALL) && !contains(operations, newOperation)) {
                operations.add(newOperation);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean isKey(Set<Resource> keys, String key) {
        try {
            return keys.contains(Resource.valueOf(key));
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
