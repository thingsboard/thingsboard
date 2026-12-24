// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.sql.query;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.EntityType;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AlarmOriginatorPermissionSqlTest {

    // The customer-owned originator types come from EntityType.GROUP_ENTITY_TYPES and their tables from
    // EntityType#getTableName: a change to either shows here instead of as alarms missing for read-by-originator users
    @Test
    void customerOwnedOriginatorTablesAreTheGroupEntityTypeTables() {
        assertThat(AlarmOriginatorPermissionSql.CUSTOMER_OWNED_TABLES).containsExactlyInAnyOrderEntriesOf(Map.of(
                EntityType.DEVICE, "device",
                EntityType.ASSET, "asset",
                EntityType.ENTITY_VIEW, "entity_view",
                EntityType.EDGE, "edge",
                EntityType.DASHBOARD, "dashboard",
                EntityType.USER, "tb_user",
                EntityType.AGENT, "agent"));
    }

}
