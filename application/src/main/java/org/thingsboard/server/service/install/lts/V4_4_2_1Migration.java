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

    private static final String DEVICE_BATCH_SQL = "SELECT id, tenant_id, additional_info FROM device " +
            "WHERE id > ? AND additional_info LIKE '%" + DataConstants.LAST_CONNECTED_GATEWAY + "%' ORDER BY id LIMIT ?";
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
        UUID cursor = MIN_UUID;
        long checked = 0;
        long created = 0;
        long skipped = 0;
        while (true) {
            List<DeviceRow> batch = jdbcTemplate.query(DEVICE_BATCH_SQL, (rs, rowNum) ->
                    new DeviceRow((UUID) rs.getObject("id"), (UUID) rs.getObject("tenant_id"), rs.getString("additional_info")), cursor, batchSize);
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
                // Any other failure propagates, so the version is not recorded and the next start retries the migration.
                if (createRelation(row, gatewayUuid, tenantGatewayTenants)) {
                    created++;
                }
            }
            checked += batch.size();
            cursor = batch.get(batch.size() - 1).id();
        }
        log.info("Gateway relations migration checked {} device(s) with lastConnectedGateway, created {} relation(s), skipped {} malformed",
                checked, created, skipped);
    }

    private boolean createRelation(DeviceRow row, UUID gatewayUuid, Map<UUID, Optional<UUID>> tenantGatewayTenants) {
        if (gatewayUuid == null || gatewayUuid.equals(row.id())) {
            return false;
        }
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
        EntityRelation relation = new EntityRelation(gatewayId, deviceId, GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON);
        ObjectNode additionalInfo = JacksonUtil.newObjectNode().put("source", DataConstants.LAST_CONNECTED_GATEWAY);
        relation.setAdditionalInfo(additionalInfo);
        relationService.saveRelation(tenantId, relation);
        return true;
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

    private record DeviceRow(UUID id, UUID tenantId, String additionalInfo) {}

}
