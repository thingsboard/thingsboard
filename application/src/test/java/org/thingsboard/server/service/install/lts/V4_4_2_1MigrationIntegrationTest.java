// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.controller.AbstractControllerTest;
import org.thingsboard.server.dao.relation.RelationService;
import org.thingsboard.server.dao.service.DaoSqlTest;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.thingsboard.server.service.transport.DefaultTransportApiService.GATEWAY_CREATED_RELATION;

@DaoSqlTest
@TestPropertySource(properties = "install.gateway_relations_batch_size=2")
public class V4_4_2_1MigrationIntegrationTest extends AbstractControllerTest {

    @Autowired
    private V4_4_2_1Migration migration;
    @Autowired
    private RelationService relationService;

    private Device tenantGateway;

    @Before
    public void beforeTest() throws Exception {
        loginTenantAdmin();
        tenantGateway = saveDevice("Tenant gateway", true, null);
    }

    @Test
    public void createsRelationsOnlyForTenantGatewaysAndIsIdempotent() throws Exception {
        Customer customer = new Customer();
        customer.setTitle("Gateway customer");
        customer = doPost("/api/customer", customer, Customer.class);
        Device customerGateway = saveDevice("Customer gateway", true, null);
        doPost("/api/owner/CUSTOMER/" + customer.getId().getId() + "/DEVICE/" + customerGateway.getId().getId()).andExpect(status().isOk());
        Device notGateway = saveDevice("Not a gateway", false, null);

        Device servedByTenantGateway = saveDevice("Served by tenant gateway", false, tenantGateway.getId().toString());
        Device alreadyRelated = saveDevice("Already related", false, tenantGateway.getId().toString());
        EntityRelation existing = new EntityRelation(tenantGateway.getId(), alreadyRelated.getId(), GATEWAY_CREATED_RELATION);
        relationService.saveRelation(tenantId, existing);
        Device servedByCustomerGateway = saveDevice("Served by customer gateway", false, customerGateway.getId().toString());
        Device servedByNotGateway = saveDevice("Served by not a gateway", false, notGateway.getId().toString());
        Device servedByMissingGateway = saveDevice("Served by missing gateway", false, UUID.randomUUID().toString());
        Device brokenHistory = saveDevice("Broken history", false, "not-a-uuid");

        migration.applyAfterCommit();
        migration.applyAfterCommit();

        EntityRelation created = relationService.getRelation(tenantId, tenantGateway.getId(), servedByTenantGateway.getId(),
                GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON);
        assertThat(created).isNotNull();
        assertThat(created.getAdditionalInfo().get("source").asText()).isEqualTo(DataConstants.LAST_CONNECTED_GATEWAY);
        assertThat(relationService.findByTo(tenantId, alreadyRelated.getId(), RelationTypeGroup.COMMON)).hasSize(1);
        JsonNode existingInfo = relationService.getRelation(tenantId, tenantGateway.getId(), alreadyRelated.getId(),
                GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON).getAdditionalInfo();
        assertThat(existingInfo == null || !existingInfo.has("source")).isTrue();

        assertNoCreatedRelation(customerGateway.getId(), servedByCustomerGateway.getId());
        assertNoCreatedRelation(notGateway.getId(), servedByNotGateway.getId());
        assertThat(relationService.findByTo(tenantId, servedByMissingGateway.getId(), RelationTypeGroup.COMMON)).isEmpty();
        assertThat(relationService.findByTo(tenantId, brokenHistory.getId(), RelationTypeGroup.COMMON)).isEmpty();
    }

    private void assertNoCreatedRelation(DeviceId from, DeviceId to) {
        assertThat(relationService.checkRelation(tenantId, from, to, GATEWAY_CREATED_RELATION, RelationTypeGroup.COMMON)).isFalse();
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
