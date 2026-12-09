// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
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
import java.util.stream.Collectors;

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
 * Idempotent: a role that already excludes RULE_ENGINE_CALL wherever it excludes WRITE is left untouched.
 */
@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class V4_4_2_1Migration implements Migration {

    // Keyset-paginated: the next batch of generic roles whose excluded permissions name WRITE, after the cursor id.
    // The quotes keep WRITE_ATTRIBUTES, WRITE_TELEMETRY and similar from matching.
    static final String ROLES_EXCLUDING_WRITE_SQL = """
            SELECT id, tenant_id FROM role
            WHERE id > ? AND type = 'GENERIC' AND excluded_permissions LIKE '%"WRITE"%'
            ORDER BY id LIMIT ?
            """;

    private static final UUID MIN_UUID = new UUID(0L, 0L);
    private static final String WRITE = Operation.WRITE.name();
    private static final String ALL = Operation.ALL.name();
    private static final String RULE_ENGINE_CALL = Operation.RULE_ENGINE_CALL.name();

    /**
     * Permission keys under which excluding WRITE used to deny rule engine REST API calls: every resource that can be
     * the originator of {@code /api/rule-engine/...} (those that list {@link Operation#RULE_ENGINE_CALL}), and ALL.
     */
    static final Set<Resource> RULE_ENGINE_ORIGINATOR_RESOURCES = Resource.operationsByResource.entrySet().stream()
            .filter(e -> e.getValue().contains(Operation.RULE_ENGINE_CALL))
            .map(Map.Entry::getKey)
            .collect(Collectors.toUnmodifiableSet());

    private static final RowMapper<RoleRef> ROLE_REF_MAPPER = (rs, rowNum) ->
            new RoleRef(TenantId.fromUUID((UUID) rs.getObject("tenant_id")), new RoleId((UUID) rs.getObject("id")));

    private final JdbcTemplate jdbcTemplate;
    private final RoleService roleService;
    private final UserPermissionsService userPermissionsService;

    @Value("${install.role_rule_engine_call_batch_size:1000}")
    private int batchSize;

    @Override
    public String getVersion() {
        return "4.4.2.1";
    }

    @Override
    public void applyAfterCommit() {
        int checked = 0;
        int updated = 0;
        UUID cursor = MIN_UUID;
        while (true) {
            List<RoleRef> batch = jdbcTemplate.query(ROLES_EXCLUDING_WRITE_SQL, ROLE_REF_MAPPER, cursor, batchSize);
            for (RoleRef ref : batch) {
                if (excludeRuleEngineCall(ref)) {
                    updated++;
                }
            }
            checked += batch.size();
            if (batch.size() < batchSize) {
                break;
            }
            cursor = batch.get(batch.size() - 1).roleId().getId();
        }
        log.info("Excluded {} where {} is excluded: {} of {} role(s) with {} excluded updated",
                RULE_ENGINE_CALL, WRITE, updated, checked, WRITE);
    }

    private boolean excludeRuleEngineCall(RoleRef ref) {
        Role role = roleService.findRoleById(ref.tenantId(), ref.roleId());
        if (role == null || role.getType() != RoleType.GENERIC
                || !excludeRuleEngineCallWhereWriteIsExcluded(role.getExcludedPermissions())) {
            return false;
        }
        try {
            // Through the service, so the role cache is evicted and the role reaches edges
            Role savedRole = roleService.saveRole(ref.tenantId(), role);
            // saveRole does not evict the merged permissions cached per user; without this the users of the role keep
            // the RULE_ENGINE_CALL they gained until their cache entries expire
            userPermissionsService.onRoleUpdated(savedRole);
            return true;
        } catch (Exception e) {
            log.error("[{}] Failed to exclude {} from role [{}] ({}): its users may be able to call the rule engine REST API",
                    ref.tenantId(), RULE_ENGINE_CALL, role.getName(), role.getId(), e);
            return false;
        }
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

    record RoleRef(TenantId tenantId, RoleId roleId) {
    }
}
