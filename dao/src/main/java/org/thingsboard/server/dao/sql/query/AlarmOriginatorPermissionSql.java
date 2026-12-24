// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.sql.query;

import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.permission.MergedGroupTypePermissionInfo;
import org.thingsboard.server.common.data.permission.MergedUserPermissions;
import org.thingsboard.server.common.data.permission.Resource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Builds the SQL predicate that keeps only the alarms whose originator the user can read, for a user who reads alarms
 * only by originator ({@link org.thingsboard.server.common.data.permission.AlarmReadPermissions#isReadByOriginatorOnly(MergedUserPermissions)}). It follows the read
 * rules of the entity query ({@code DefaultEntityQueryRepository}):
 * <ul>
 *   <li>a tenant-level user reads an entity type with generic READ on its resource, or an entity in an entity group
 *   they have READ on;</li>
 *   <li>a customer user reads, with generic READ, the entities of a group entity type ({@link EntityType#GROUP_ENTITY_TYPES})
 *   owned by their customer or one of its sub-customers (a customer: itself and its sub-customers), and the entities
 *   in the entity groups they have READ on.</li>
 * </ul>
 * Unlike the entity query, a customer user reads no other originator types (roles, scheduler events, reports, ...,
 * which a customer can own but which don't raise alarms): their alarms fail closed.
 * <p>
 * Every sub-select is uncorrelated, so the predicate is also valid inside a distributed (Citus) query; there the
 * sub-customer recursion is resolved up front, as the entity query does it ({@link ReferenceRecursions}).
 */
final class AlarmOriginatorPermissionSql {

    private static final List<EntityType> CUSTOMER_ORIGINATOR_TYPES = EntityType.GROUP_ENTITY_TYPES;

    // The tables of the customer-owned originator types, matched by their customer; a customer is matched by its id
    static final Map<EntityType, String> CUSTOMER_OWNED_TABLES = CUSTOMER_ORIGINATOR_TYPES.stream()
            .filter(type -> type != EntityType.CUSTOMER)
            .collect(Collectors.toUnmodifiableMap(Function.identity(), EntityType::getTableName));

    private static final String PARAM_PREFIX = "alarm_originator_";
    // The parameters of the sub-customers recursion the entity query shares (HIERARCHICAL_SUB_CUSTOMERS_QUERY)
    private static final String TENANT_PARAM = "permissions_tenant_id";
    private static final String CUSTOMER_PARAM = "permissions_customer_id";

    private AlarmOriginatorPermissionSql() {
    }

    /**
     * @param alias      alias of the alarm table or view in the query, with {@code originator_id} and {@code originator_type}
     *                   (the {@link EntityType} ordinal, as the alarm table stores it)
     * @param customerId          the user's customer, or null (or the null id) for a tenant-level user
     * @param maxResolvedEntities the cap on the sub-customers resolved up front under Citus
     * @return a parenthesized predicate to AND into the query's where clause
     */
    static String build(SqlQueryContext ctx, NamedParameterJdbcTemplate jdbcTemplate, int maxResolvedEntities, String alias,
                        TenantId tenantId, CustomerId customerId, MergedUserPermissions permissions) {
        boolean tenantUser = customerId == null || customerId.isNullUid();
        ctx.addUuidParameter(TENANT_PARAM, tenantId.getId());
        String subCustomers = null;
        List<String> fullyReadableTypes = new ArrayList<>();
        List<String> clauses = new ArrayList<>();
        Map<Resource, MergedGroupTypePermissionInfo> readPermissions = permissions.getReadEntityPermissions();
        for (EntityType type : originatorTypes(tenantUser)) {
            MergedGroupTypePermissionInfo read = readPermissions.get(Resource.resourceFromEntityType(type));
            if (read == null) {
                continue;
            }
            if (tenantUser && read.isHasGenericRead()) {
                fullyReadableTypes.add(Integer.toString(type.ordinal()));
                continue;
            }
            List<String> readable = new ArrayList<>();
            if (read.isHasGenericRead()) {
                if (subCustomers == null) {
                    ctx.addUuidParameter(CUSTOMER_PARAM, customerId.getId());
                    subCustomers = ReferenceRecursions.subCustomersInClause(ctx, jdbcTemplate, maxResolvedEntities);
                }
                if (type == EntityType.CUSTOMER) {
                    readable.add(alias + ".originator_id in " + subCustomers);
                } else {
                    readable.add(alias + ".originator_id in (select o.id from " + CUSTOMER_OWNED_TABLES.get(type) + " o where o.tenant_id = :"
                            + TENANT_PARAM + " and o.customer_id in " + subCustomers + ")");
                }
            }
            List<EntityGroupId> groupIds = read.getEntityGroupIds();
            if (groupIds != null && !groupIds.isEmpty()) {
                String groupsParam = PARAM_PREFIX + "groups_" + type.name().toLowerCase();
                ctx.addUuidListParameter(groupsParam, groupIds.stream().map(EntityGroupId::getId).toList());
                readable.add(alias + ".originator_id in (select re.to_id from relation re where re.from_id in (:" + groupsParam + ")"
                        + " and re.from_type = 'ENTITY_GROUP' and re.relation_type_group = 'FROM_ENTITY_GROUP'"
                        + " and re.relation_type = 'Contains' and re.to_type = '" + type.name() + "')");
            }
            if (!readable.isEmpty()) {
                clauses.add("(" + alias + ".originator_type = " + type.ordinal() + " and (" + String.join(" or ", readable) + "))");
            }
        }
        if (!fullyReadableTypes.isEmpty()) {
            clauses.add(0, alias + ".originator_type in (" + String.join(", ", fullyReadableTypes) + ")");
        }
        return clauses.isEmpty() ? "(false)" : "(" + String.join(" or ", clauses) + ")";
    }

    // A tenant-level user may read any entity type through generic READ (integrations, rule chains, ... raise alarms
    // too); a customer user reads only the group entity types. Both in enum order, for a stable SQL text.
    private static List<EntityType> originatorTypes(boolean tenantUser) {
        if (tenantUser) {
            return Arrays.stream(EntityType.values()).filter(type -> Resource.resourceFromEntityType(type) != null).toList();
        }
        return CUSTOMER_ORIGINATOR_TYPES;
    }

}
