// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.relation.RelationService;
import org.thingsboard.server.queue.util.TbCoreComponent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.thingsboard.server.service.transport.DefaultTransportApiService.GATEWAY_CREATED_RELATION;

/**
 * Turns the {@code lastConnectedGateway} history of tenant gateways into {@code Created} relations, so the gateway
 * access check no longer needs that history once this version is recorded (see {@code LastConnectedGatewayFallback}).
 * A forced re-run recreates a deleted relation while the device still points to the gateway, so revoking access
 * means deleting the relation and clearing {@code lastConnectedGateway}.
 */
@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class V4_4_2_1Migration implements Migration {

    public static final String VERSION = "4.4.2.1";

    private static final String DEVICE_BATCH_SQL = "SELECT id, tenant_id, customer_id, additional_info FROM device " +
            "WHERE id > ? AND additional_info LIKE '%" + DataConstants.LAST_CONNECTED_GATEWAY + "%' ORDER BY id LIMIT ?";
    private static final String GATEWAY_SQL = "SELECT tenant_id, customer_id, additional_info FROM device WHERE id = ?";
    private static final String DROP_HISTORY_SQL = "UPDATE device SET additional_info = ? WHERE id = ?";
    private static final UUID MIN_UUID = new UUID(0L, 0L);

    private final JdbcTemplate jdbcTemplate;
    private final DeviceService deviceService;
    private final RelationService relationService;

    @Value("${install.gateway_relations_batch_size:1000}")
    private int batchSize;

    @Override
    public String getVersion() {
        return VERSION;
    }

    @Override
    public void applyAfterCommit() {
        Map<UUID, Optional<UUID>> tenantGatewayTenants = new HashMap<>();
        HistoryScan scan = scanHistory((row, gatewayUuid, counts) -> {
            if (createRelation(row, gatewayUuid, tenantGatewayTenants)) {
                counts.created++;
            }
        });
        log.info("Gateway relations migration checked {} device(s) with lastConnectedGateway, created {} relation(s), skipped {} malformed",
                scan.checked, scan.created, scan.skipped);
    }

    /**
     * CE source only, before the CE to PE conversion makes every gateway tenant-owned: customer gateway history the fixed
     * 4.3 check allowed (same customer) becomes a relation, the rest is dropped so {@link #applyAfterCommit()} cannot
     * relate a denied pair. Kept off {@link Migration}, so the no-downtime and forced paths never run it.
     */
    public void resolveCustomerGatewayHistoryBeforeCeConversion() {
        Map<UUID, Optional<GatewayRow>> gateways = new HashMap<>();
        HistoryScan scan = scanHistory((row, gatewayUuid, counts) -> {
            Optional<GatewayRow> gateway = gateways.computeIfAbsent(gatewayUuid, this::findGatewayRow);
            // Tenant gateways are left to applyAfterCommit, as are missing gateways and devices that are not gateways
            if (gateway.isEmpty() || !gateway.get().tenantId().equals(row.tenantId()) || isTenantOwned(gateway.get().customerId())) {
                return;
            }
            TenantId tenantId = TenantId.fromUUID(row.tenantId());
            DeviceId gatewayId = new DeviceId(gatewayUuid);
            DeviceId deviceId = new DeviceId(row.id());
            if (relationService.checkRelation(tenantId, gatewayId, deviceId, GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON)) {
                return;
            }
            if (gateway.get().customerId().equals(row.customerId())) {
                saveHistoryRelation(tenantId, gatewayId, deviceId);
                counts.created++;
            } else {
                dropHistory(row);
                counts.dropped++;
                log.warn("[{}] Dropped lastConnectedGateway of device [{}]: gateway [{}] belongs to another customer",
                        row.tenantId(), row.id(), gatewayUuid);
            }
        });
        log.info("Customer gateway history before the CE conversion: checked {} device(s), created {} relation(s), dropped {}, skipped {} malformed",
                scan.checked, scan.created, scan.dropped, scan.skipped);
    }

    private HistoryScan scanHistory(HistoryHandler handler) {
        HistoryScan scan = new HistoryScan();
        UUID cursor = MIN_UUID;
        while (true) {
            List<DeviceRow> batch = jdbcTemplate.query(DEVICE_BATCH_SQL, (rs, rowNum) -> new DeviceRow((UUID) rs.getObject("id"),
                    (UUID) rs.getObject("tenant_id"), (UUID) rs.getObject("customer_id"), rs.getString("additional_info")), cursor, batchSize);
            if (batch.isEmpty()) {
                return scan;
            }
            for (DeviceRow row : batch) {
                UUID gatewayUuid;
                try {
                    gatewayUuid = getLastConnectedGateway(row.additionalInfo());
                } catch (IllegalArgumentException e) {
                    scan.skipped++;
                    log.warn("[{}] Skipping device with malformed lastConnectedGateway: {}", row.id(), e.getMessage());
                    continue;
                }
                // Any other failure propagates, so nothing is recorded and the next run retries the whole step.
                if (gatewayUuid != null && !gatewayUuid.equals(row.id())) {
                    handler.handle(row, gatewayUuid, scan);
                }
            }
            scan.checked += batch.size();
            cursor = batch.get(batch.size() - 1).id();
        }
    }

    private boolean createRelation(DeviceRow row, UUID gatewayUuid, Map<UUID, Optional<UUID>> tenantGatewayTenants) {
        TenantId tenantId = TenantId.fromUUID(row.tenantId());
        Optional<UUID> gatewayTenant = tenantGatewayTenants.computeIfAbsent(gatewayUuid, id -> findTenantGatewayTenant(tenantId, new DeviceId(id)));
        if (gatewayTenant.isEmpty() || !gatewayTenant.get().equals(row.tenantId())) {
            return false;
        }
        DeviceId gatewayId = new DeviceId(gatewayUuid);
        DeviceId deviceId = new DeviceId(row.id());
        if (relationService.checkRelation(tenantId, gatewayId, deviceId, GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON)) {
            return false;
        }
        saveHistoryRelation(tenantId, gatewayId, deviceId);
        return true;
    }

    private void saveHistoryRelation(TenantId tenantId, DeviceId gatewayId, DeviceId deviceId) {
        EntityRelation relation = new EntityRelation(gatewayId, deviceId, GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON);
        relation.setAdditionalInfo(JacksonUtil.newObjectNode().put("source", DataConstants.LAST_CONNECTED_GATEWAY));
        relationService.saveRelation(tenantId, relation);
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

    private Optional<UUID> findTenantGatewayTenant(TenantId tenantId, DeviceId gatewayId) {
        Device gateway = deviceService.findDeviceById(tenantId, gatewayId);
        if (gateway == null) {
            return Optional.empty();
        }
        JsonNode info = gateway.getAdditionalInfo();
        boolean isGateway = info != null && info.has(DataConstants.GATEWAY_PARAMETER) && info.get(DataConstants.GATEWAY_PARAMETER).asBoolean();
        boolean tenantOwned = gateway.getCustomerId() == null || gateway.getCustomerId().isNullUid();
        return isGateway && tenantOwned ? Optional.of(gateway.getTenantId().getId()) : Optional.empty();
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

    private static final class HistoryScan {
        long checked;
        long created;
        long dropped;
        long skipped;
    }

    @FunctionalInterface
    private interface HistoryHandler {
        void handle(DeviceRow row, UUID gatewayUuid, HistoryScan scan);
    }

}
