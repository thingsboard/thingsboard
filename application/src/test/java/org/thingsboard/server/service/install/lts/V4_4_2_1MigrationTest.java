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
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.relation.RelationService;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class V4_4_2_1MigrationTest {

    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
    private final UUID gatewayId = UUID.randomUUID();

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private RelationService relationService;
    @InjectMocks
    private V4_4_2_1Migration migration;

    @Test
    public void failureOtherThanMalformedHistoryStopsMigration() throws Exception {
        mockDeviceBatch(historyRow(UUID.randomUUID(), tenantId.getId()));
        mockTenantGateway();
        doThrow(new RuntimeException("Connection refused")).when(relationService).saveRelation(eq(tenantId), any());

        assertThatThrownBy(migration::applyAfterCommit).hasMessage("Connection refused");
    }

    @Test
    public void historyOnDeviceOfAnotherTenantDoesNotHideGatewayFromItsOwnDevices() throws Exception {
        UUID ownDevice = UUID.randomUUID();
        mockDeviceBatch(historyRow(UUID.randomUUID(), UUID.randomUUID()), historyRow(ownDevice, tenantId.getId()));
        mockTenantGateway();

        migration.applyAfterCommit();

        verify(relationService).saveRelation(eq(tenantId), argThat(relation -> relation.getTo().getId().equals(ownDevice)));
    }

    private ResultSet historyRow(UUID deviceId, UUID deviceTenantId) throws SQLException {
        ResultSet row = mock(ResultSet.class);
        when(row.getObject("id")).thenReturn(deviceId);
        when(row.getObject("tenant_id")).thenReturn(deviceTenantId);
        when(row.getString("additional_info")).thenReturn("{\"" + DataConstants.LAST_CONNECTED_GATEWAY + "\":\"" + gatewayId + "\"}");
        return row;
    }

    private void mockDeviceBatch(ResultSet... rows) {
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), any(), any())).thenAnswer(invocation -> {
            RowMapper<?> mapper = invocation.getArgument(1);
            List<Object> batch = new ArrayList<>();
            for (int i = 0; i < rows.length; i++) {
                batch.add(mapper.mapRow(rows[i], i));
            }
            return batch;
        }).thenReturn(List.of());
    }

    private void mockTenantGateway() throws SQLException {
        ResultSet gateway = mock(ResultSet.class);
        when(gateway.getObject("tenant_id")).thenReturn(tenantId.getId());
        when(gateway.getString("additional_info")).thenReturn("{\"" + DataConstants.GATEWAY_PARAMETER + "\":true}");
        when(jdbcTemplate.query(anyString(), any(RowMapper.class), eq(gatewayId)))
                .thenAnswer(invocation -> List.of(invocation.<RowMapper<?>>getArgument(1).mapRow(gateway, 0)));
    }

}
