// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.dao.sql.query;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.CollectionUtils;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.alarm.AlarmSeverity;
import org.thingsboard.server.common.data.alarm.AlarmStatusFilter;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.permission.AlarmReadPermissions;
import org.thingsboard.server.common.data.permission.MergedUserPermissions;
import org.thingsboard.server.common.data.permission.QueryContext;
import org.thingsboard.server.common.data.query.AlarmCountQuery;
import org.thingsboard.server.common.data.query.AlarmData;
import org.thingsboard.server.common.data.query.AlarmDataPageLink;
import org.thingsboard.server.common.data.query.AlarmDataQuery;
import org.thingsboard.server.common.data.query.EntityDataSortOrder;
import org.thingsboard.server.common.data.query.EntityKey;
import org.thingsboard.server.common.data.query.EntityKeyType;
import org.thingsboard.server.dao.model.ModelConstants;
import org.thingsboard.server.dao.sql.citus.CitusSettings;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Repository
@Slf4j
public class DefaultAlarmQueryRepository implements AlarmQueryRepository {

    private static final Map<String, String> alarmFieldColumnMap = new HashMap<>();

    private static final String SEVERITY_RANK = "case a." + ModelConstants.ALARM_SEVERITY_PROPERTY
            + Arrays.stream(AlarmSeverity.values())
            .map(severity -> " when '" + severity.name() + "' then " + severity.ordinal())
            .collect(Collectors.joining())
            + " else " + AlarmSeverity.values().length + " end";

    private static final Set<String> ALARM_TABLE_SORT_COLUMNS = Set.of(ModelConstants.CREATED_TIME_PROPERTY, ModelConstants.ALARM_ACK_TS_PROPERTY,
            ModelConstants.ALARM_CLEAR_TS_PROPERTY, ModelConstants.ALARM_ASSIGN_TS_PROPERTY, ModelConstants.ALARM_END_TS_PROPERTY,
            ModelConstants.ALARM_START_TS_PROPERTY, ModelConstants.ALARM_ACKNOWLEDGED_PROPERTY, ModelConstants.ALARM_CLEARED_PROPERTY,
            ModelConstants.ALARM_TYPE_PROPERTY, ModelConstants.ALARM_SEVERITY_PROPERTY, ModelConstants.ALARM_ORIGINATOR_ID_PROPERTY,
            ModelConstants.ALARM_ORIGINATOR_TYPE_PROPERTY, ModelConstants.ALARM_ASSIGNEE_ID_PROPERTY);

    private static final String ASSIGNEE_EMAIL_KEY = "assigneeEmail";
    private static final String ASSIGNEE_LAST_NAME_KEY = "assigneeLastName";
    private static final String ASSIGNEE_FIRST_NAME_KEY = "assigneeFirstName";
    private static final String ASSIGNEE_ID_KEY = "assigneeId";
    private static final String ASSIGNEE_KEY = "assignee";

    static {
        alarmFieldColumnMap.put("createdTime", ModelConstants.CREATED_TIME_PROPERTY);
        alarmFieldColumnMap.put("ackTs", ModelConstants.ALARM_ACK_TS_PROPERTY);
        alarmFieldColumnMap.put("ackTime", ModelConstants.ALARM_ACK_TS_PROPERTY);
        alarmFieldColumnMap.put("clearTs", ModelConstants.ALARM_CLEAR_TS_PROPERTY);
        alarmFieldColumnMap.put("clearTime", ModelConstants.ALARM_CLEAR_TS_PROPERTY);
        alarmFieldColumnMap.put("assignTime", ModelConstants.ALARM_ASSIGN_TS_PROPERTY);
        alarmFieldColumnMap.put("details", ModelConstants.ADDITIONAL_INFO_PROPERTY);
        alarmFieldColumnMap.put("endTs", ModelConstants.ALARM_END_TS_PROPERTY);
        alarmFieldColumnMap.put("endTime", ModelConstants.ALARM_END_TS_PROPERTY);
        alarmFieldColumnMap.put("startTs", ModelConstants.ALARM_START_TS_PROPERTY);
        alarmFieldColumnMap.put("startTime", ModelConstants.ALARM_START_TS_PROPERTY);
        alarmFieldColumnMap.put("acknowledged", ModelConstants.ALARM_ACKNOWLEDGED_PROPERTY);
        alarmFieldColumnMap.put("cleared", ModelConstants.ALARM_CLEARED_PROPERTY);
        alarmFieldColumnMap.put("type", ModelConstants.ALARM_TYPE_PROPERTY);
        alarmFieldColumnMap.put("severity", ModelConstants.ALARM_SEVERITY_PROPERTY);
        alarmFieldColumnMap.put("originatorId", ModelConstants.ALARM_ORIGINATOR_ID_PROPERTY);
        alarmFieldColumnMap.put("originatorType", ModelConstants.ALARM_ORIGINATOR_TYPE_PROPERTY);
        alarmFieldColumnMap.put(ASSIGNEE_ID_KEY, ModelConstants.ALARM_ASSIGNEE_ID_PROPERTY);
        alarmFieldColumnMap.put("originator", ModelConstants.ALARM_ORIGINATOR_NAME_PROPERTY);
        alarmFieldColumnMap.put("originatorLabel", ModelConstants.ALARM_ORIGINATOR_LABEL_PROPERTY);
        alarmFieldColumnMap.put(ASSIGNEE_FIRST_NAME_KEY, ModelConstants.ALARM_ASSIGNEE_FIRST_NAME_PROPERTY);
        alarmFieldColumnMap.put(ASSIGNEE_LAST_NAME_KEY, ModelConstants.ALARM_ASSIGNEE_LAST_NAME_PROPERTY);
        alarmFieldColumnMap.put(ASSIGNEE_EMAIL_KEY, ModelConstants.ALARM_ASSIGNEE_EMAIL_PROPERTY);
        alarmFieldColumnMap.put("originatorDisplayName", ModelConstants.ALARM_ORIGINATOR_DISPLAY_NAME_PROPERTY);
    }

    private static final String FIELDS_SELECTION = "select a.id as id," +
            " a.created_time as created_time," +
            " a.ack_ts as ack_ts," +
            " a.clear_ts as clear_ts," +
            " a.assign_ts as assign_ts," +
            " a.assignee_id as assignee_id," +
            " a.additional_info as additional_info," +
            " a.end_ts as end_ts," +
            " a.originator_id as originator_id," +
            " a.originator_type as originator_type," +
            " a.propagate as propagate," +
            " a.propagate_to_owner as propagate_to_owner," +
            " a.propagate_to_owner_hierarchy as propagate_to_owner_hierarchy," +
            " a.propagate_to_tenant as propagate_to_tenant," +
            " a.severity as severity," +
            " a.start_ts as start_ts," +
            " a.tenant_id as tenant_id, " +
            " a.customer_id as customer_id, " +
            " a.propagate_relation_types as propagate_relation_types, " +
            " a.type as type, " +
            " a.originator_name as originator_name, " +
            " a.originator_label as originator_label, " +
            " coalesce(a.originator_label, a.originator_name) as originator_display_name, " +
            " a.assignee_first_name as assignee_first_name, " +
            " a.assignee_last_name as assignee_last_name, " +
            " a.assignee_email as assignee_email, " +
            " a.cleared as cleared, " +
            " a.acknowledged as acknowledged, ";

    // Strict equality on originator_id (in addition to alarm_id) is required in both plain-PostgreSQL and Citus
    // modes: on Citus it co-locates the join so it prunes to a single shard, and on plain PostgreSQL it keeps the
    // predicate identical. The trade-off is that an entity_alarm row with a NULL originator_id -- written by a
    // pre-4.3.1.4 node during a rolling upgrade -- is dropped by this inner join: entity-scoped
    // (searchPropagatedAlarms) reads UNDER-REPORT such rows (missing from results, not merely returned slower)
    // until they are repaired. The 4.3.1.4 migration (see V4_3_1_4Migration) backfills pre-existing rows once and
    // logs detection/repair guidance for the sysadmin to run manually after the whole cluster is upgraded.
    private static final String JOIN_ENTITY_ALARMS = "inner join entity_alarm ea on a.id = ea.alarm_id and a.originator_id = ea.originator_id ";

    protected final NamedParameterJdbcTemplate jdbcTemplate;
    private final TransactionTemplate transactionTemplate;

    private final DefaultQueryLogComponent queryLog;
    private final CitusSettings citusSettings;

    // The cap the entity query applies to a recursion resolved up front under Citus (DefaultEntityQueryRepository)
    @Value("${database.citus.relation_query.max_resolved_entities:1000000}")
    int maxResolvedEntities;

    public DefaultAlarmQueryRepository(NamedParameterJdbcTemplate jdbcTemplate, TransactionTemplate transactionTemplate,
                                       DefaultQueryLogComponent queryLog, CitusSettings citusSettings) {
        this.jdbcTemplate = jdbcTemplate;
        this.transactionTemplate = transactionTemplate;
        this.queryLog = queryLog;
        this.citusSettings = citusSettings;
    }

    @Override
    public PageData<AlarmData> findAlarmDataByQueryForEntities(TenantId tenantId, CustomerId customerId, MergedUserPermissions mergedUserPermissions,
                                                               AlarmDataQuery query, Collection<EntityId> orderedEntityIds) {
        return findAlarmData(tenantId, null, customerId, mergedUserPermissions, query, orderedEntityIds);
    }

    @Override
    public PageData<AlarmData> findAlarmDataByQuery(TenantId tenantId, CustomerId customerId, MergedUserPermissions mergedUserPermissions, AlarmDataQuery query) {
        return findAlarmData(tenantId, customerId, customerId, mergedUserPermissions, query, null);
    }

    /**
     * @param customerId     the owner to scope an owner-scoped query ({@code orderedEntityIds == null}) to
     * @param userCustomerId the customer of the user the query runs for, null for a tenant-level user: it decides which
     *                       originators a user who reads alarms only by originator can read
     */
    private PageData<AlarmData> findAlarmData(TenantId tenantId, CustomerId customerId, CustomerId userCustomerId, MergedUserPermissions mergedUserPermissions,
                                              AlarmDataQuery query, Collection<EntityId> orderedEntityIds) {
        if (!AlarmReadPermissions.canReadAlarms(mergedUserPermissions)) {
            return PageData.emptyPageData();
        }
        boolean readByOriginatorOnly = AlarmReadPermissions.isReadByOriginatorOnly(mergedUserPermissions);
        boolean ownerScoped = orderedEntityIds == null;
        return transactionTemplate.execute(trStatus -> {
            AlarmDataPageLink pageLink = query.getPageLink();
            boolean searchPropagatedAlarms = !ownerScoped && pageLink.isSearchPropagatedAlarms();
            SqlQueryContext ctx = new SqlQueryContext(new QueryContext(tenantId, null, EntityType.ALARM, mergedUserPermissions, null), citusSettings.isEnabled());
            StringBuilder selectPart = new StringBuilder(FIELDS_SELECTION);
            StringBuilder fromPart = new StringBuilder(" from alarm_info a ");
            StringBuilder wherePart = new StringBuilder(" where ");
            StringBuilder sortPart = new StringBuilder(" order by ");
            StringBuilder joinPart = new StringBuilder();
            boolean addAnd = false;
            if (ownerScoped) {
                selectPart.append(" a.originator_id as entity_id ");
                ctx.addUuidParameter("owner_tenant_id", tenantId.getId());
                wherePart.append(" a.tenant_id = :owner_tenant_id");
                if (customerId != null && !customerId.isNullUid()) {
                    ctx.addUuidParameter("owner_customer_id", customerId.getId());
                    wherePart.append(" and a.customer_id = :owner_customer_id");
                }
                if (readByOriginatorOnly) {
                    wherePart.append(" and ").append(AlarmOriginatorPermissionSql.build(ctx, jdbcTemplate, maxResolvedEntities, "a", tenantId, userCustomerId, mergedUserPermissions));
                }
                addAnd = true;
            } else if (searchPropagatedAlarms) {
                selectPart.append(" ea.entity_id as entity_id ");
                fromPart.append(JOIN_ENTITY_ALARMS);
                wherePart.append(buildPermissionsQuery(tenantId, ctx, mergedUserPermissions));
                if (readByOriginatorOnly) {
                    wherePart.append(" and ").append(AlarmOriginatorPermissionSql.build(ctx, jdbcTemplate, maxResolvedEntities, "a", tenantId, userCustomerId, mergedUserPermissions));
                }
                addAnd = true;
            } else {
                // The originators are the given entities, which the entity query already checked the user can read
                selectPart.append(" a.originator_id as entity_id ");
            }
            if (!ownerScoped) {
                ctx.addUuidListParameter("entity_ids", orderedEntityIds.stream().map(EntityId::getId).collect(Collectors.toList()));
            }
            EntityDataSortOrder sortOrder = pageLink.getSortOrder();
            if (ownerScoped && (sortOrder == null || !EntityKeyType.ALARM_FIELD.equals(sortOrder.getKey().getType()))) {
                sortOrder = new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, "createdTime"), EntityDataSortOrder.Direction.DESC);
            }

            if (sortOrder != null && EntityKeyType.ALARM_FIELD.equals(sortOrder.getKey().getType()) && ASSIGNEE_KEY.equalsIgnoreCase(sortOrder.getKey().getKey())) {
                sortOrder = new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, ASSIGNEE_EMAIL_KEY), sortOrder.getDirection());
            }

            List<EntityKey> alarmFields = new ArrayList<>();
            for (EntityKey key : query.getAlarmFields()) {
                if (EntityKeyType.ALARM_FIELD.equals(key.getType()) && ASSIGNEE_KEY.equalsIgnoreCase(key.getKey())) {
                    alarmFields.add(new EntityKey(EntityKeyType.ALARM_FIELD, ASSIGNEE_ID_KEY));
                    alarmFields.add(new EntityKey(EntityKeyType.ALARM_FIELD, ASSIGNEE_FIRST_NAME_KEY));
                    alarmFields.add(new EntityKey(EntityKeyType.ALARM_FIELD, ASSIGNEE_LAST_NAME_KEY));
                    alarmFields.add(new EntityKey(EntityKeyType.ALARM_FIELD, ASSIGNEE_EMAIL_KEY));
                } else {
                    alarmFields.add(key);
                }
            }

            String textSearchQuery = buildTextSearchQuery(ctx, alarmFields, pageLink.getTextSearch());
            if (sortOrder != null && sortOrder.getKey().getType().equals(EntityKeyType.ALARM_FIELD)) {
                String sortOrderKey = sortOrder.getKey().getKey();
                if ("status".equalsIgnoreCase(sortOrderKey)) {
                    selectPart.append(", a.status as status ");
                }
                String sortColumn = alarmFieldColumnMap.getOrDefault(sortOrderKey, sortOrderKey);
                sortPart.append(ModelConstants.ALARM_SEVERITY_PROPERTY.equals(sortColumn) ? SEVERITY_RANK : sortColumn)
                        .append(" ").append(sortOrder.getDirection().name());
                if (ownerScoped) {
                    sortPart.append(", a.created_time desc, a.id desc");
                } else if (searchPropagatedAlarms) {
                    wherePart.append(" and ea.entity_id in (:entity_ids)");
                } else {
                    addAndIfNeeded(wherePart, addAnd);
                    addAnd = true;
                    wherePart.append(" a.originator_id in (:entity_ids)");
                }
            } else {
                joinPart.append(" inner join (select * from (VALUES");
                int entityIdIdx = 0;
                int lastEntityIdIdx = orderedEntityIds.size() - 1;
                for (EntityId entityId : orderedEntityIds) {
                    joinPart.append("(uuid('").append(entityId.getId().toString()).append("'), ").append(entityIdIdx).append(")");
                    if (entityIdIdx != lastEntityIdIdx) {
                        joinPart.append(",");
                    } else {
                        joinPart.append(")");
                    }
                    entityIdIdx++;
                }
                joinPart.append(" as e(id, priority)) e ");
                if (searchPropagatedAlarms) {
                    if (textSearchQuery.isEmpty()) {
                        joinPart.append("on ea.entity_id = e.id");
                    } else {
                        joinPart.append("on a.entity_id = e.id");
                    }
                } else {
                    joinPart.append("on a.originator_id = e.id");
                }
                sortPart.append("e.priority");
            }

            long startTs;
            long endTs;
            if (pageLink.getTimeWindow() > 0) {
                if (pageLink.getStartTs() > 0) {
                    startTs = pageLink.getStartTs();
                    endTs = startTs + pageLink.getTimeWindow();
                } else {
                    endTs = System.currentTimeMillis();
                    startTs = endTs - pageLink.getTimeWindow();
                }
            } else {
                startTs = pageLink.getStartTs();
                endTs = pageLink.getEndTs();
            }

            if (startTs > 0) {
                addAndIfNeeded(wherePart, addAnd);
                addAnd = true;
                ctx.addLongParameter("startTime", startTs);
                wherePart.append("a.created_time >= :startTime");
                if (searchPropagatedAlarms) {
                    wherePart.append(" and ea.created_time >= :startTime");
                }
            }

            if (endTs > 0) {
                addAndIfNeeded(wherePart, addAnd);
                addAnd = true;
                ctx.addLongParameter("endTime", endTs);
                wherePart.append("a.created_time <= :endTime");
                if (searchPropagatedAlarms) {
                    wherePart.append(" and ea.created_time <= :endTime");
                }
            }

            if (pageLink.getTypeList() != null && !pageLink.getTypeList().isEmpty()) {
                addAndIfNeeded(wherePart, addAnd);
                addAnd = true;
                ctx.addStringListParameter("alarmTypes", pageLink.getTypeList());
                wherePart.append("a.type in (:alarmTypes)");
                if (searchPropagatedAlarms) {
                    wherePart.append(" and ea.alarm_type in (:alarmTypes)");
                }
            }

            if (pageLink.getSeverityList() != null && !pageLink.getSeverityList().isEmpty()) {
                addAndIfNeeded(wherePart, addAnd);
                addAnd = true;
                ctx.addStringListParameter("alarmSeverities", pageLink.getSeverityList().stream().map(AlarmSeverity::name).collect(Collectors.toList()));
                wherePart.append("a.severity in (:alarmSeverities)");
            }

            AlarmStatusFilter asf = AlarmStatusFilter.from(pageLink.getStatusList());
            if (asf.hasAnyFilter()) {
                if (asf.hasAckFilter()) {
                    addAndIfNeeded(wherePart, addAnd);
                    addAnd = true;
                    ctx.addBooleanParameter("ackStatus", asf.getAckFilter());
                    wherePart.append(" a.acknowledged = :ackStatus");
                }
                if (asf.hasClearFilter()) {
                    addAndIfNeeded(wherePart, addAnd);
                    // addAnd = true; // not needed but stored as an example if someone adds new conditions
                    ctx.addBooleanParameter("clearStatus", asf.getClearFilter());
                    wherePart.append(" a.cleared = :clearStatus");
                }
            }

            if (pageLink.getAssigneeId() != null) {
                addAndIfNeeded(wherePart, addAnd);
                addAnd = true;
                ctx.addUuidParameter("assigneeId", pageLink.getAssigneeId().getId());
                wherePart.append(" a.assignee_id = :assigneeId");
            }

            String mainQuery = String.format("%s%s", selectPart, fromPart);
            if (textSearchQuery.isEmpty()) {
                mainQuery = String.format("%s%s%s", mainQuery, joinPart, wherePart);
            } else {
                mainQuery = String.format("select * from (%s%s) a %s WHERE %s", mainQuery, wherePart, joinPart, textSearchQuery);
            }
            String countQuery = ownerScoped && textSearchQuery.isEmpty()
                    ? String.format("select count(*) from alarm a %s", wherePart)
                    : String.format("select count(*) from (%s) result", mainQuery);
            long queryTs = System.currentTimeMillis();
            int totalElements;
            try {
                totalElements = jdbcTemplate.queryForObject(countQuery, ctx, Integer.class);
            } finally {
                queryLog.logQuery(ctx, countQuery, System.currentTimeMillis() - queryTs);
            }
            if (totalElements == 0) {
                return AlarmDataAdapter.createAlarmData(pageLink, Collections.emptyList(), totalElements, orderedEntityIds);
            }

            String dataQuery = mainQuery + sortPart;

            int startIndex = pageLink.getPageSize() * pageLink.getPage();
            String limitPart = pageLink.getPageSize() > 0 ? String.format(" limit %s offset %s", pageLink.getPageSize(), startIndex) : "";
            if (ownerScoped && textSearchQuery.isEmpty() && ALARM_TABLE_SORT_COLUMNS.contains(alarmFieldColumnMap.getOrDefault(sortOrder.getKey().getKey(), sortOrder.getKey().getKey()))) {
                dataQuery = String.format("%s%s where a.id in (select a.id from alarm a %s%s%s)%s", selectPart, fromPart, wherePart, sortPart, limitPart, sortPart);
            } else {
                dataQuery = dataQuery + limitPart;
            }
            queryTs = System.currentTimeMillis();
            List<Map<String, Object>> rows;
            try {
                rows = jdbcTemplate.queryForList(dataQuery, ctx);
            } finally {
                queryLog.logQuery(ctx, dataQuery, System.currentTimeMillis() - queryTs);
            }
            return AlarmDataAdapter.createAlarmData(pageLink, rows, totalElements, orderedEntityIds);
        });
    }

    @Override
    public long countAlarmsByQuery(TenantId tenantId, CustomerId customerId, MergedUserPermissions mergedUserPermissions, AlarmCountQuery query, Collection<EntityId> orderedEntityIds) {
        SqlQueryContext ctx = new SqlQueryContext(new QueryContext(tenantId, customerId, EntityType.ALARM, mergedUserPermissions, null), citusSettings.isEnabled());

        if (query.isSearchPropagatedAlarms()) {
            if (query.getEntityFilter() == null) {
                ctx.append("select count(distinct(a.id)) from alarm_info a ");
            } else {
                ctx.append("select count(a.id) from alarm_info a ");
            }
            ctx.append(JOIN_ENTITY_ALARMS);
            if (orderedEntityIds != null) {
                if (orderedEntityIds.isEmpty()) {
                    return 0;
                }
                ctx.addUuidListParameter("entity_filter_entity_ids", orderedEntityIds.stream().map(EntityId::getId).collect(Collectors.toList()));
                ctx.append("where ea.entity_id in (:entity_filter_entity_ids)");
            } else {
                ctx.append("where a.tenant_id = :tenantId and ea.tenant_id = :tenantId");
                ctx.addUuidParameter("tenantId", tenantId.getId());
                if (customerId != null && !customerId.isNullUid()) {
                    ctx.append(" and a.customer_id = :customerId and ea.customer_id = :customerId");
                    ctx.addUuidParameter("customerId", customerId.getId());
                }
            }
            if (AlarmReadPermissions.isReadByOriginatorOnly(mergedUserPermissions)) {
                ctx.append(" and " + AlarmOriginatorPermissionSql.build(ctx, jdbcTemplate, maxResolvedEntities, "a", tenantId, customerId, mergedUserPermissions));
            }
        } else {
            ctx.append("select count(id) from alarm_info a ");
            if (orderedEntityIds != null) {
                if (orderedEntityIds.isEmpty()) {
                    return 0;
                }
                ctx.addUuidListParameter("entity_filter_entity_ids", orderedEntityIds.stream().map(EntityId::getId).collect(Collectors.toList()));
                // No originator filter: the originators are the given entities, which the entity query already checked
                ctx.append("where a.originator_id in (:entity_filter_entity_ids)");
            } else {
                ctx.append("where a.tenant_id = :tenantId");
                ctx.addUuidParameter("tenantId", tenantId.getId());
                if (customerId != null && !customerId.isNullUid()) {
                    ctx.append(" and a.customer_id = :customerId");
                    ctx.addUuidParameter("customerId", customerId.getId());
                }
                if (AlarmReadPermissions.isReadByOriginatorOnly(mergedUserPermissions)) {
                    ctx.append(" and " + AlarmOriginatorPermissionSql.build(ctx, jdbcTemplate, maxResolvedEntities, "a", tenantId, customerId, mergedUserPermissions));
                }
            }
        }

        long startTs;
        long endTs;
        if (query.getTimeWindow() > 0) {
            endTs = System.currentTimeMillis();
            startTs = endTs - query.getTimeWindow();
        } else {
            startTs = query.getStartTs();
            endTs = query.getEndTs();
        }

        if (startTs > 0) {
            ctx.append(" and a.created_time >= :startTime");
            ctx.addLongParameter("startTime", startTs);
            if (query.isSearchPropagatedAlarms()) {
                ctx.append(" and ea.created_time >= :startTime");
            }
        }

        if (endTs > 0) {
            ctx.append(" and a.created_time <= :endTime");
            ctx.addLongParameter("endTime", endTs);
            if (query.isSearchPropagatedAlarms()) {
                ctx.append(" and ea.created_time <= :endTime");
            }
        }

        if (!CollectionUtils.isEmpty(query.getTypeList())) {
            ctx.append(" and a.type in (:alarmTypes)");
            ctx.addStringListParameter("alarmTypes", query.getTypeList());
            if (query.isSearchPropagatedAlarms()) {
                ctx.append(" and ea.alarm_type in (:alarmTypes)");
            }
        }

        if (query.getSeverityList() != null && !query.getSeverityList().isEmpty()) {
            ctx.append(" and a.severity in (:alarmSeverities)");
            ctx.addStringListParameter("alarmSeverities", query.getSeverityList().stream().map(AlarmSeverity::name).collect(Collectors.toList()));
        }

        AlarmStatusFilter asf = AlarmStatusFilter.from(query.getStatusList());
        if (asf.hasAnyFilter()) {
            if (asf.hasAckFilter()) {
                ctx.append(" and a.acknowledged = :ackStatus");
                ctx.addBooleanParameter("ackStatus", asf.getAckFilter());
            }
            if (asf.hasClearFilter()) {
                ctx.append(" and a.cleared = :clearStatus");
                ctx.addBooleanParameter("clearStatus", asf.getClearFilter());
            }
        }

        if (query.getAssigneeId() != null) {
            ctx.addUuidParameter("assigneeId", query.getAssigneeId().getId());
            ctx.append(" and a.assignee_id = :assigneeId");
        }

        return transactionTemplate.execute(trStatus -> {
            long queryTs = System.currentTimeMillis();
            try {
                return jdbcTemplate.queryForObject(ctx.getQuery(), ctx, Long.class);
            } finally {
                queryLog.logQuery(ctx, ctx.getQuery(), System.currentTimeMillis() - queryTs);
            }
        });
    }

    @Override
    public Set<AlarmSeverity> findAlarmSeverities(TenantId tenantId, CustomerId userCustomerId, MergedUserPermissions mergedUserPermissions,
                                                  EntityId entityId, AlarmStatusFilter asf, UUID assigneeId) {
        if (!AlarmReadPermissions.canReadAlarms(mergedUserPermissions)) {
            return Collections.emptySet();
        }
        // The severities of the alarms propagated to the entity, as AlarmRepository#findAlarmSeverities finds them
        SqlQueryContext ctx = new SqlQueryContext(new QueryContext(tenantId, userCustomerId, EntityType.ALARM, mergedUserPermissions, null), citusSettings.isEnabled());
        ctx.append("select distinct a.severity from alarm a ");
        ctx.append(JOIN_ENTITY_ALARMS);
        ctx.append("where a.tenant_id = :severities_tenant_id and ea.tenant_id = :severities_tenant_id"
                + " and ea.entity_id = :severities_entity_id and ea.entity_type = :severities_entity_type");
        ctx.addUuidParameter("severities_tenant_id", tenantId.getId());
        ctx.addUuidParameter("severities_entity_id", entityId.getId());
        ctx.addStringParameter("severities_entity_type", entityId.getEntityType().name());
        if (asf.hasClearFilter()) {
            ctx.append(" and a.cleared = :clearStatus");
            ctx.addBooleanParameter("clearStatus", asf.getClearFilter());
        }
        if (asf.hasAckFilter()) {
            ctx.append(" and a.acknowledged = :ackStatus");
            ctx.addBooleanParameter("ackStatus", asf.getAckFilter());
        }
        if (assigneeId != null) {
            ctx.append(" and a.assignee_id = :assigneeId");
            ctx.addUuidParameter("assigneeId", assigneeId);
        }
        if (AlarmReadPermissions.isReadByOriginatorOnly(mergedUserPermissions)) {
            ctx.append(" and " + AlarmOriginatorPermissionSql.build(ctx, jdbcTemplate, maxResolvedEntities, "a", tenantId, userCustomerId, mergedUserPermissions));
        }
        long queryTs = System.currentTimeMillis();
        try {
            return jdbcTemplate.queryForList(ctx.getQuery(), ctx, String.class).stream()
                    .map(AlarmSeverity::valueOf)
                    .collect(Collectors.toSet());
        } finally {
            queryLog.logQuery(ctx, ctx.getQuery(), System.currentTimeMillis() - queryTs);
        }
    }

    private String buildTextSearchQuery(SqlQueryContext ctx, List<EntityKey> selectionMapping, String searchText) {
        if (!StringUtils.isEmpty(searchText) && selectionMapping != null && !selectionMapping.isEmpty()) {
            String lowerSearchText = searchText.toLowerCase() + "%";
            List<String> searchPredicates = selectionMapping.stream()
                    .map(mapping -> alarmFieldColumnMap.get(mapping.getKey()))
                    .filter(Objects::nonNull)
                    .map(mapping -> {
                                String paramName = mapping + "_lowerSearchText";
                                ctx.addStringParameter(paramName, lowerSearchText);
                                return String.format("cast(%s as varchar) ILIKE concat('%%', :%s, '%%')", mapping, paramName);
                            }
                    ).collect(Collectors.toList());
            return String.format("%s", String.join(" or ", searchPredicates));
        } else {
            return "";
        }
    }

    private String buildPermissionsQuery(TenantId tenantId, SqlQueryContext ctx, MergedUserPermissions mergedUserPermissions) {
        StringBuilder permissionsQuery = new StringBuilder();
        ctx.addUuidParameter("permissions_tenant_id", tenantId.getId());
        permissionsQuery.append(" a.tenant_id = :permissions_tenant_id and ea.tenant_id = :permissions_tenant_id ");
        return permissionsQuery.toString();
    }

    private void addAndIfNeeded(StringBuilder wherePart, boolean addAnd) {
        if (addAnd) {
            wherePart.append(" and ");
        }
    }
}
