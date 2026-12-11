// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.relation.RelationService;

import java.sql.ResultSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class V4_4_2_1MigrationTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private DeviceService deviceService;
    @Mock
    private RelationService relationService;
    @InjectMocks
    private V4_4_2_1Migration migration;

    @Test
    public void failureOtherThanMalformedHistoryStopsMigration() throws Exception {
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        Device gateway = new Device(new DeviceId(UUID.randomUUID()));
        gateway.setTenantId(tenantId);
        gateway.setAdditionalInfo(JacksonUtil.newObjectNode().put(DataConstants.GATEWAY_PARAMETER, true));

        ResultSet row = mock(ResultSet.class);
        when(row.getObject("id")).thenReturn(UUID.randomUUID());
        when(row.getObject("tenant_id")).thenReturn(tenantId.getId());
        when(row.getString("additional_info")).thenReturn("{\"" + DataConstants.LAST_CONNECTED_GATEWAY + "\":\"" + gateway.getId().getId() + "\"}");
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any()))
                .thenAnswer(invocation -> List.of(invocation.<RowMapper<?>>getArgument(1).mapRow(row, 0)))
                .thenReturn(List.of());
        when(deviceService.findDeviceById(tenantId, gateway.getId())).thenReturn(gateway);
        doThrow(new RuntimeException("Connection refused")).when(relationService).saveRelation(eq(tenantId), any());

        assertThatThrownBy(migration::applyAfterCommit).hasMessage("Connection refused");
    }

}
