// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.entitiy.alarm;

import org.thingsboard.server.common.data.alarm.AlarmInfo;
import org.thingsboard.server.common.data.alarm.AlarmQuery;
import org.thingsboard.server.common.data.alarm.AlarmQueryV2;
import org.thingsboard.server.common.data.alarm.AlarmSearchStatus;
import org.thingsboard.server.common.data.alarm.AlarmSeverity;
import org.thingsboard.server.common.data.alarm.AlarmStatusFilter;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.SortOrder;
import org.thingsboard.server.common.data.page.TimePageLink;
import org.thingsboard.server.common.data.query.AlarmData;
import org.thingsboard.server.common.data.query.AlarmDataPageLink;
import org.thingsboard.server.common.data.query.AlarmDataQuery;
import org.thingsboard.server.common.data.query.EntityDataSortOrder;
import org.thingsboard.server.common.data.query.EntityKey;
import org.thingsboard.server.common.data.query.EntityKeyType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Turns the alarm REST queries ({@link AlarmQuery}, {@link AlarmQueryV2}) into an {@link AlarmDataQuery}, for a user who
 * reads alarms only by originator: the alarm data queries apply the originator filter, the REST queries can't. The
 * paging, time window, status, severity, type and assignee filters and the sort carry over.
 * <p>
 * Two differences from the REST queries a user who reads alarms with READ gets:
 * <ul>
 *   <li>Text search matches the alarm type and severity, not the status: the alarm data text search has no status
 *   field, and adding one would change the text search of every alarm widget.</li>
 *   <li>The sort properties are the alarm fields ({@link #SORT_KEYS}); any other is rejected.</li>
 * </ul>
 */
public final class ReadByOriginatorAlarmQueries {

    private static final String CREATED_TIME = "createdTime";

    // REST sort properties (alarm info fields) mapped to the alarm data query's alarm field keys
    private static final Map<String, String> SORT_KEYS = Map.ofEntries(
            Map.entry(CREATED_TIME, CREATED_TIME),
            Map.entry("type", "type"),
            Map.entry("severity", "severity"),
            Map.entry("status", "status"),
            Map.entry("acknowledged", "acknowledged"),
            Map.entry("cleared", "cleared"),
            Map.entry("startTs", "startTs"),
            Map.entry("endTs", "endTs"),
            Map.entry("ackTs", "ackTs"),
            Map.entry("clearTs", "clearTs"),
            Map.entry("assignTs", "assignTime"),
            Map.entry("originatorId", "originatorId"),
            Map.entry("originatorType", "originatorType"),
            Map.entry("originatorName", "originator"),
            Map.entry("originatorLabel", "originatorLabel"),
            Map.entry("assigneeId", "assigneeId"),
            Map.entry("assigneeEmail", "assigneeEmail"),
            Map.entry("assigneeFirstName", "assigneeFirstName"),
            Map.entry("assigneeLastName", "assigneeLastName"));

    private static final List<EntityKey> TEXT_SEARCH_FIELDS = List.of(
            new EntityKey(EntityKeyType.ALARM_FIELD, "type"),
            new EntityKey(EntityKeyType.ALARM_FIELD, "severity"));

    private ReadByOriginatorAlarmQueries() {
    }

    /**
     * @param propagated true for the alarms of an entity (propagated to it), false for the alarms of the user's owner
     */
    public static AlarmDataQuery toAlarmDataQuery(AlarmQuery query, boolean propagated) {
        return toAlarmDataQuery(query.getPageLink(), Collections.emptyList(), toSearchStatuses(AlarmStatusFilter.from(query)),
                Collections.emptyList(), query.getAssigneeId(), propagated);
    }

    public static AlarmDataQuery toAlarmDataQuery(AlarmQueryV2 query, boolean propagated) {
        return toAlarmDataQuery(query.getPageLink(), query.getTypeList(), query.getStatusList(), query.getSeverityList(),
                query.getAssigneeId(), propagated);
    }

    // A copy, so the response carries the alarm info only and not the alarm data's entity and latest values
    public static PageData<AlarmInfo> toAlarmInfoPage(PageData<AlarmData> alarms) {
        return alarms.mapData(AlarmInfo::new);
    }

    private static AlarmDataQuery toAlarmDataQuery(TimePageLink pageLink, List<String> types, List<AlarmSearchStatus> statuses,
                                                   List<AlarmSeverity> severities, UserId assigneeId, boolean propagated) {
        AlarmDataPageLink alarmPageLink = new AlarmDataPageLink(pageLink.getPageSize(), pageLink.getPage(), pageLink.getTextSearch(),
                toSortOrder(pageLink.getSortOrder()), false, propagated,
                orZero(pageLink.getStartTime()), orZero(pageLink.getEndTime()), 0,
                types, statuses, severities, assigneeId);
        return new AlarmDataQuery(null, alarmPageLink, Collections.emptyList(), Collections.emptyList(), Collections.emptyList(), TEXT_SEARCH_FIELDS);
    }

    // Unsorted means newest first. An unknown sort property is rejected: the alarm data query puts the key into its SQL
    private static EntityDataSortOrder toSortOrder(SortOrder sortOrder) {
        String key = CREATED_TIME;
        if (sortOrder != null) {
            key = SORT_KEYS.get(sortOrder.getProperty());
            if (key == null) {
                throw new IllegalArgumentException("Unsupported sort property: " + sortOrder.getProperty());
            }
        }
        EntityDataSortOrder.Direction direction = sortOrder != null && sortOrder.getDirection() == SortOrder.Direction.ASC
                ? EntityDataSortOrder.Direction.ASC : EntityDataSortOrder.Direction.DESC;
        return new EntityDataSortOrder(new EntityKey(EntityKeyType.ALARM_FIELD, key), direction);
    }

    private static List<AlarmSearchStatus> toSearchStatuses(AlarmStatusFilter filter) {
        List<AlarmSearchStatus> statuses = new ArrayList<>();
        if (filter.hasClearFilter()) {
            statuses.add(filter.getClearFilter() ? AlarmSearchStatus.CLEARED : AlarmSearchStatus.ACTIVE);
        }
        if (filter.hasAckFilter()) {
            statuses.add(filter.getAckFilter() ? AlarmSearchStatus.ACK : AlarmSearchStatus.UNACK);
        }
        return statuses;
    }

    private static long orZero(Long value) {
        return value != null ? value : 0;
    }

}
