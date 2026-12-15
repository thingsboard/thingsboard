// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.dao.relation.RelationService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.thingsboard.server.service.transport.DefaultTransportApiService.GATEWAY_CREATED_RELATION;

/**
 * CE source only, before the CE to PE conversion makes every gateway tenant-owned: customer gateway history the fixed
 * 4.3 check allowed (same customer) becomes a {@code Created} relation, the rest is dropped, so after the conversion
 * {@code lastConnectedGateway} gives a former customer gateway no access to another customer's device.
 */
@Slf4j
@Component
@Profile("install")
@RequiredArgsConstructor
public class CustomerGatewayHistoryResolver {

    // A primary-key window with the history filtered in Java: a filtered LIMIT could rescan the table on every batch
    private static final String DEVICE_BATCH_SQL = "SELECT id, tenant_id, customer_id, additional_info FROM device " +
            "WHERE id > ? ORDER BY id LIMIT ?";
    private static final String GATEWAY_SQL = "SELECT tenant_id, customer_id, additional_info FROM device WHERE id = ?";
    private static final String DROP_HISTORY_SQL = "UPDATE device SET additional_info = ? WHERE id = ?";
    private static final UUID MIN_UUID = new UUID(0L, 0L);

    private final JdbcTemplate jdbcTemplate;
    private final RelationService relationService;

    @Value("${install.gateway_relations_batch_size:50000}")
    private int batchSize;

    public void resolveBeforeCeConversion() {
        Map<UUID, Optional<GatewayRow>> gateways = new HashMap<>();
        long checked = 0;
        long created = 0;
        long dropped = 0;
        long skipped = 0;
        UUID cursor = MIN_UUID;
        while (true) {
            List<DeviceRow> batch = jdbcTemplate.query(DEVICE_BATCH_SQL, (rs, rowNum) -> new DeviceRow((UUID) rs.getObject("id"),
                    (UUID) rs.getObject("tenant_id"), (UUID) rs.getObject("customer_id"), rs.getString("additional_info")), cursor, batchSize);
            if (batch.isEmpty()) {
                break;
            }
            for (DeviceRow row : batch) {
                UUID gatewayUuid;
                try {
                    gatewayUuid = getLastConnectedGateway(row.additionalInfo());
                } catch (IllegalArgumentException e) {
                    skipped++;
                    log.warn("[{}] Skipping device with malformed lastConnectedGateway: {}", row.id(), e.getMessage());
                    continue;
                }
                if (gatewayUuid == null || gatewayUuid.equals(row.id())) {
                    continue;
                }
                Optional<GatewayRow> gateway = gateways.computeIfAbsent(gatewayUuid, this::findGatewayRow);
                // History of tenant gateways, missing gateways and devices that are not gateways is left as it is
                if (gateway.isEmpty() || !gateway.get().tenantId().equals(row.tenantId()) || isTenantOwned(gateway.get().customerId())) {
                    continue;
                }
                TenantId tenantId = TenantId.fromUUID(row.tenantId());
                DeviceId gatewayId = new DeviceId(gatewayUuid);
                DeviceId deviceId = new DeviceId(row.id());
                // An existing relation also marks a pair resolved by an earlier, partially converted run
                if (relationService.checkRelation(tenantId, gatewayId, deviceId, GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON)) {
                    continue;
                }
                if (gateway.get().customerId().equals(row.customerId())) {
                    EntityRelation relation = new EntityRelation(gatewayId, deviceId, GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON);
                    relation.setAdditionalInfo(JacksonUtil.newObjectNode().put("source", DataConstants.LAST_CONNECTED_GATEWAY));
                    relationService.saveRelation(tenantId, relation);
                    created++;
                } else {
                    dropHistory(row);
                    dropped++;
                    log.warn("[{}] Dropped lastConnectedGateway of device [{}]: gateway [{}] belongs to another customer",
                            row.tenantId(), row.id(), gatewayUuid);
                }
            }
            checked += batch.size();
            cursor = batch.get(batch.size() - 1).id();
        }
        log.info("Customer gateway history before the CE conversion: checked {} device(s), created {} relation(s), dropped {}, skipped {} malformed",
                checked, created, dropped, skipped);
    }

    private Optional<GatewayRow> findGatewayRow(UUID gatewayUuid) {
        return jdbcTemplate.query(GATEWAY_SQL, (rs, rowNum) -> new GatewayRow((UUID) rs.getObject("tenant_id"),
                        (UUID) rs.getObject("customer_id"), rs.getString("additional_info")), gatewayUuid)
                .stream().findFirst().filter(GatewayRow::isGateway);
    }

    private void dropHistory(DeviceRow row) {
        ObjectNode info = (ObjectNode) JacksonUtil.toJsonNode(row.additionalInfo());
        info.remove(DataConstants.LAST_CONNECTED_GATEWAY);
        jdbcTemplate.update(DROP_HISTORY_SQL, JacksonUtil.toString(info), row.id());
    }

    private static boolean isTenantOwned(UUID customerId) {
        return customerId == null || EntityId.NULL_UUID.equals(customerId);
    }

    private static UUID getLastConnectedGateway(String additionalInfo) {
        if (additionalInfo == null || !additionalInfo.contains(DataConstants.LAST_CONNECTED_GATEWAY)) {
            return null;
        }
        JsonNode info = JacksonUtil.toJsonNode(additionalInfo);
        JsonNode gateway = info != null ? info.get(DataConstants.LAST_CONNECTED_GATEWAY) : null;
        return gateway != null && gateway.isTextual() ? UUID.fromString(gateway.asText()) : null;
    }

    private record DeviceRow(UUID id, UUID tenantId, UUID customerId, String additionalInfo) {}

    private record GatewayRow(UUID tenantId, UUID customerId, String additionalInfo) {

        boolean isGateway() {
            try {
                JsonNode info = JacksonUtil.toJsonNode(additionalInfo);
                return info != null && info.has(DataConstants.GATEWAY_PARAMETER) && info.get(DataConstants.GATEWAY_PARAMETER).asBoolean();
            } catch (IllegalArgumentException e) {
                return false;
            }
        }

    }

}
