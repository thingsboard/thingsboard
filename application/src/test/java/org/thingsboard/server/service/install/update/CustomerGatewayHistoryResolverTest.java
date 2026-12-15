// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.update;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.controller.AbstractControllerTest;
import org.thingsboard.server.dao.device.DeviceService;
import org.thingsboard.server.dao.relation.RelationService;
import org.thingsboard.server.dao.service.DaoSqlTest;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.thingsboard.server.service.transport.DefaultTransportApiService.GATEWAY_CREATED_RELATION;

@DaoSqlTest
public class CustomerGatewayHistoryResolverTest extends AbstractControllerTest {

    @Autowired
    private RelationService relationService;
    @Autowired
    private DeviceService deviceService;

    private CustomerGatewayHistoryResolver resolver;

    @Before
    public void beforeTest() throws Exception {
        loginTenantAdmin();
        resolver = new CustomerGatewayHistoryResolver(jdbcTemplate, relationService);
        ReflectionTestUtils.setField(resolver, "batchSize", 2);
    }

    @Test
    public void relatesSameCustomerHistoryDropsForeignHistoryAndIsIdempotent() throws Exception {
        Customer customerA = saveCustomer("Customer A");
        Customer customerB = saveCustomer("Customer B");
        Device customerGateway = assignTo(saveDevice("Customer gateway", true, null), customerA);
        Device tenantGateway = saveDevice("Tenant gateway", true, null);
        Device notGateway = assignTo(saveDevice("Not a gateway", false, null), customerA);

        Device sameCustomer = assignTo(saveDevice("Same customer", false, customerGateway.getId().toString()), customerA);
        Device otherCustomer = assignTo(saveDevice("Other customer", false, customerGateway.getId().toString()), customerB);
        Device tenantDevice = saveDevice("Tenant device", false, customerGateway.getId().toString());
        Device servedByTenantGateway = assignTo(saveDevice("Served by tenant gateway", false, tenantGateway.getId().toString()), customerB);
        Device servedByNotGateway = assignTo(saveDevice("Served by not a gateway", false, notGateway.getId().toString()), customerB);
        Device servedByMissingGateway = saveDevice("Served by missing gateway", false, UUID.randomUUID().toString());
        Device brokenHistory = saveDevice("Broken history", false, "not-a-uuid");

        resolver.resolveBeforeCeConversion();
        resolver.resolveBeforeCeConversion();

        assertThat(createdRelationTargets(customerGateway)).containsExactly(sameCustomer.getId().getId());
        EntityRelation created = relationService.getRelation(tenantId, customerGateway.getId(), sameCustomer.getId(),
                GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON);
        assertThat(created.getAdditionalInfo().get("source").asText()).isEqualTo(DataConstants.LAST_CONNECTED_GATEWAY);
        assertThat(lastConnectedGatewayOf(sameCustomer)).isEqualTo(customerGateway.getId().toString());
        assertThat(lastConnectedGatewayOf(otherCustomer)).isNull();
        assertThat(lastConnectedGatewayOf(tenantDevice)).isNull();

        assertThat(createdRelationTargets(tenantGateway)).isEmpty();
        assertThat(createdRelationTargets(notGateway)).isEmpty();
        assertThat(lastConnectedGatewayOf(servedByTenantGateway)).isEqualTo(tenantGateway.getId().toString());
        assertThat(lastConnectedGatewayOf(servedByNotGateway)).isEqualTo(notGateway.getId().toString());
        assertThat(lastConnectedGatewayOf(servedByMissingGateway)).isNotNull();
        assertThat(lastConnectedGatewayOf(brokenHistory)).isEqualTo("not-a-uuid");
    }

    /**
     * The CE conversion is not atomic: a rerun can find a device converted before its gateway, or a gateway converted
     * before its device, and must keep the history it related on the first run.
     */
    @Test
    public void keepsRelatedHistoryWhenRerunAfterAPartialConversion() throws Exception {
        Customer customerA = saveCustomer("Customer A");
        Customer customerB = saveCustomer("Customer B");
        Device gatewayConvertedLast = assignTo(saveDevice("Gateway converted last", true, null), customerA);
        Device gatewayConvertedFirst = assignTo(saveDevice("Gateway converted first", true, null), customerA);
        Device deviceConvertedFirst = assignTo(saveDevice("Device converted first", false, gatewayConvertedLast.getId().toString()), customerA);
        Device deviceConvertedLast = assignTo(saveDevice("Device converted last", false, gatewayConvertedFirst.getId().toString()), customerA);
        Device foreign = assignTo(saveDevice("Foreign", false, gatewayConvertedFirst.getId().toString()), customerB);
        Device foreignButRelated = assignTo(saveDevice("Foreign but related", false, gatewayConvertedFirst.getId().toString()), customerB);
        relationService.saveRelation(tenantId, new EntityRelation(gatewayConvertedFirst.getId(), foreignButRelated.getId(), GATEWAY_CREATED_RELATION));

        resolver.resolveBeforeCeConversion();
        convertToTenant(deviceConvertedFirst, gatewayConvertedFirst);
        resolver.resolveBeforeCeConversion();
        convertToTenant(gatewayConvertedLast, deviceConvertedLast, foreign, foreignButRelated);

        assertThat(createdRelationTargets(gatewayConvertedLast)).containsExactly(deviceConvertedFirst.getId().getId());
        assertThat(createdRelationTargets(gatewayConvertedFirst))
                .containsExactlyInAnyOrder(deviceConvertedLast.getId().getId(), foreignButRelated.getId().getId());
        assertThat(lastConnectedGatewayOf(deviceConvertedFirst)).isEqualTo(gatewayConvertedLast.getId().toString());
        assertThat(lastConnectedGatewayOf(deviceConvertedLast)).isEqualTo(gatewayConvertedFirst.getId().toString());
        assertThat(lastConnectedGatewayOf(foreignButRelated)).isEqualTo(gatewayConvertedFirst.getId().toString());
        assertThat(lastConnectedGatewayOf(foreign)).isNull();
    }

    private Customer saveCustomer(String title) {
        Customer customer = new Customer();
        customer.setTitle(title);
        return doPost("/api/customer", customer, Customer.class);
    }

    private Device assignTo(Device device, Customer customer) throws Exception {
        doPost("/api/owner/CUSTOMER/" + customer.getId().getId() + "/DEVICE/" + device.getId().getId()).andExpect(status().isOk());
        return device;
    }

    private void convertToTenant(Device... devices) throws Exception {
        List<DeviceId> ids = Arrays.stream(devices).map(Device::getId).toList();
        for (Device device : deviceService.findDevicesByTenantIdAndIdsAsync(tenantId, ids).get()) {
            device.setCustomerId(new CustomerId(EntityId.NULL_UUID));
            deviceService.saveDevice(device);
        }
    }

    private List<UUID> createdRelationTargets(Device gateway) {
        return jdbcTemplate.queryForList("SELECT to_id FROM relation WHERE from_id = ? AND relation_type = ? AND relation_type_group = ?",
                UUID.class, gateway.getId().getId(), GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON.name());
    }

    private String lastConnectedGatewayOf(Device device) {
        JsonNode info = JacksonUtil.toJsonNode(jdbcTemplate.queryForObject("SELECT additional_info FROM device WHERE id = ?",
                String.class, device.getId().getId()));
        return info != null && info.has(DataConstants.LAST_CONNECTED_GATEWAY) ? info.get(DataConstants.LAST_CONNECTED_GATEWAY).asText() : null;
    }

    private Device saveDevice(String name, boolean gateway, String lastConnectedGateway) {
        Device device = new Device();
        device.setName(name);
        device.setType("default");
        ObjectNode additionalInfo = JacksonUtil.newObjectNode();
        if (gateway) {
            additionalInfo.put(DataConstants.GATEWAY_PARAMETER, true);
        }
        if (lastConnectedGateway != null) {
            additionalInfo.put(DataConstants.LAST_CONNECTED_GATEWAY, lastConnectedGateway);
        }
        device.setAdditionalInfo(additionalInfo);
        return doPost("/api/device", device, Device.class);
    }

}
