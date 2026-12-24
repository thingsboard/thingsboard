// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.edge;

import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.google.protobuf.AbstractMessage;
import com.google.protobuf.InvalidProtocolBufferException;
import org.junit.Assert;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.cf.CalculatedField;
import org.thingsboard.server.common.data.cf.CalculatedFieldType;
import org.thingsboard.server.common.data.cf.configuration.Argument;
import org.thingsboard.server.common.data.cf.configuration.ArgumentType;
import org.thingsboard.server.common.data.cf.configuration.ReferencedEntityKey;
import org.thingsboard.server.common.data.cf.configuration.SimpleCalculatedFieldConfiguration;
import org.thingsboard.server.common.data.cf.configuration.TimeSeriesOutput;
import org.thingsboard.server.common.data.debug.DebugSettings;
import org.thingsboard.server.common.data.id.CalculatedFieldId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.cf.CalculatedFieldService;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.gen.edge.v1.CalculatedFieldRequestMsg;
import org.thingsboard.server.gen.edge.v1.CalculatedFieldUpdateMsg;
import org.thingsboard.server.gen.edge.v1.UpdateMsgType;
import org.thingsboard.server.gen.edge.v1.UplinkMsg;
import org.thingsboard.server.gen.edge.v1.UplinkResponseMsg;
import org.thingsboard.server.service.edge.EdgeMsgConstructorUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
public class CalculatedFieldEdgeTest extends AbstractEdgeTest {

    @Autowired
    private CalculatedFieldService calculatedFieldService;
    @Autowired
    private CustomerService customerService;
    private static final String DEFAULT_CF_NAME = "Edge Test CalculatedField";
    private static final String UPDATED_CF_NAME = "Updated Edge Test CalculatedField";

    @Test
    public void testCalculatedField_create_update_delete() throws Exception {
        Device savedDevice = saveDeviceOnCloudAndVerifyDeliveryToEdge();

        // create calculatedField
        SimpleCalculatedFieldConfiguration config = new SimpleCalculatedFieldConfiguration();
        CalculatedField calculatedField = createSimpleCalculatedField(savedDevice.getId(), config);

        edgeImitator.expectMessageAmount(1);
        CalculatedField savedCalculatedField = doPost("/api/calculatedField", calculatedField, CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        AbstractMessage latestMessage = edgeImitator.getLatestMessage();
        Assert.assertTrue(latestMessage instanceof CalculatedFieldUpdateMsg);
        CalculatedFieldUpdateMsg calculatedFieldUpdateMsg = (CalculatedFieldUpdateMsg) latestMessage;
        Assert.assertEquals(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE, calculatedFieldUpdateMsg.getMsgType());
        Assert.assertEquals(savedCalculatedField.getUuidId().getMostSignificantBits(), calculatedFieldUpdateMsg.getIdMSB());
        Assert.assertEquals(savedCalculatedField.getUuidId().getLeastSignificantBits(), calculatedFieldUpdateMsg.getIdLSB());
        CalculatedField calculatedFieldFromMsg = JacksonUtil.fromString(calculatedFieldUpdateMsg.getEntity(), CalculatedField.class, true);
        Assert.assertNotNull(calculatedFieldFromMsg);

        Assert.assertEquals(DEFAULT_CF_NAME, calculatedFieldFromMsg.getName());
        Assert.assertEquals(savedDevice.getId(), calculatedFieldFromMsg.getEntityId());
        Assert.assertEquals(config, calculatedFieldFromMsg.getConfiguration());
        Assert.assertEquals(calculatedField.getAdditionalInfo(), calculatedFieldFromMsg.getAdditionalInfo());

        edgeImitator.expectMessageAmount(1);
        savedCalculatedField.setName(UPDATED_CF_NAME);
        savedCalculatedField = doPost("/api/calculatedField", savedCalculatedField, CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        latestMessage = edgeImitator.getLatestMessage();
        Assert.assertTrue(latestMessage instanceof CalculatedFieldUpdateMsg);
        calculatedFieldUpdateMsg = (CalculatedFieldUpdateMsg) latestMessage;
        calculatedFieldFromMsg = JacksonUtil.fromString(calculatedFieldUpdateMsg.getEntity(), CalculatedField.class, true);
        Assert.assertNotNull(calculatedFieldFromMsg);
        Assert.assertEquals(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, calculatedFieldUpdateMsg.getMsgType());
        Assert.assertEquals(UPDATED_CF_NAME, calculatedFieldFromMsg.getName());

        // delete calculatedField
        edgeImitator.expectMessageAmount(1);
        doDelete("/api/calculatedField/" + savedCalculatedField.getUuidId())
                .andExpect(status().isOk());
        Assert.assertTrue(edgeImitator.waitForMessages());

        latestMessage = edgeImitator.getLatestMessage();
        Assert.assertTrue(latestMessage instanceof CalculatedFieldUpdateMsg);
        calculatedFieldUpdateMsg = (CalculatedFieldUpdateMsg) latestMessage;
        Assert.assertEquals(UpdateMsgType.ENTITY_DELETED_RPC_MESSAGE, calculatedFieldUpdateMsg.getMsgType());
        Assert.assertEquals(savedCalculatedField.getUuidId().getMostSignificantBits(), calculatedFieldUpdateMsg.getIdMSB());
        Assert.assertEquals(savedCalculatedField.getUuidId().getLeastSignificantBits(), calculatedFieldUpdateMsg.getIdLSB());
    }

    @Test
    public void testCustomerCalculatedField_sentOnlyToEdgesOfThatCustomer() throws Exception {
        edgeImitator.expectMessageAmount(1);
        Customer customer = saveCustomer("Edge CF Customer", null);
        Customer otherCustomer = saveCustomer("Edge CF Other Customer", null);
        Assert.assertFalse(edgeImitator.waitForMessages(1));

        // the edge belongs to the tenant, so CFs on customers must not reach it
        edgeImitator.expectMessageAmount(1);
        CalculatedField savedCalculatedField = doPost("/api/calculatedField",
                createSimpleCalculatedField(customer.getId(), new SimpleCalculatedFieldConfiguration()), CalculatedField.class);
        CalculatedField otherCustomerCalculatedField = doPost("/api/calculatedField",
                createSimpleCalculatedField(otherCustomer.getId(), new SimpleCalculatedFieldConfiguration()), CalculatedField.class);
        Assert.assertFalse(edgeImitator.waitForMessages(2));

        changeEdgeOwnerFromTenantToCustomer(customer, 0);

        // now the edge belongs to the customer, so an update of the customer's CF reaches it
        edgeImitator.expectMessageAmount(1);
        savedCalculatedField.setName(UPDATED_CF_NAME);
        doPost("/api/calculatedField", savedCalculatedField, CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());
        CalculatedField calculatedFieldFromMsg = toCalculatedField(verifySingleCalculatedFieldMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, savedCalculatedField));
        Assert.assertEquals(customer.getId(), calculatedFieldFromMsg.getEntityId());
        Assert.assertEquals(UPDATED_CF_NAME, calculatedFieldFromMsg.getName());

        // a new CF on the customer reaches it as well
        edgeImitator.expectMessageAmount(1);
        CalculatedField newCalculatedField = createSimpleCalculatedField(customer.getId(), new SimpleCalculatedFieldConfiguration());
        newCalculatedField.setName("New customer CF");
        newCalculatedField = doPost("/api/calculatedField", newCalculatedField, CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());
        calculatedFieldFromMsg = toCalculatedField(verifySingleCalculatedFieldMsg(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE, newCalculatedField));
        Assert.assertEquals(customer.getId(), calculatedFieldFromMsg.getEntityId());

        // a CF of another customer does not
        edgeImitator.expectMessageAmount(1);
        otherCustomerCalculatedField.setName(UPDATED_CF_NAME);
        doPost("/api/calculatedField", otherCustomerCalculatedField, CalculatedField.class);
        Assert.assertFalse(edgeImitator.waitForMessages(2));

        // deleting the customer's CF reaches it
        edgeImitator.expectMessageAmount(1);
        doDelete("/api/calculatedField/" + newCalculatedField.getUuidId())
                .andExpect(status().isOk());
        Assert.assertTrue(edgeImitator.waitForMessages());
        verifySingleCalculatedFieldMsg(UpdateMsgType.ENTITY_DELETED_RPC_MESSAGE, newCalculatedField);

        changeEdgeOwnerFromCustomerToTenant(customer, 2);
    }

    @Test
    public void testCustomerCalculatedField_sentToEdgesOfSubCustomers() throws Exception {
        edgeImitator.expectMessageAmount(1);
        Customer parentCustomer = saveCustomer("Edge CF Parent Customer", null);
        Customer subCustomer = saveCustomer("Edge CF Sub Customer", parentCustomer.getId());
        Assert.assertFalse(edgeImitator.waitForMessages(1));

        // the edge belongs to the sub-customer and already holds the parent customer
        changeEdgeOwnerFromTenantToSubCustomer(parentCustomer, subCustomer, 2);

        // a CF on the parent customer reaches the sub-customer's edge
        edgeImitator.expectMessageAmount(1);
        CalculatedField savedCalculatedField = doPost("/api/calculatedField",
                createSimpleCalculatedField(parentCustomer.getId(), new SimpleCalculatedFieldConfiguration()), CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        CalculatedField calculatedFieldFromMsg = toCalculatedField(verifySingleCalculatedFieldMsg(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE, savedCalculatedField));
        Assert.assertEquals(parentCustomer.getId(), calculatedFieldFromMsg.getEntityId());

        changeEdgeOwnerFromSubCustomerToTenant(parentCustomer, subCustomer, 4);
    }

    @Test
    public void testPublicCustomerOfTenantCalculatedField_sentToTenantEdges() throws Exception {
        // the tenant's public customer is held by every tenant edge, including this tenant-owned one
        Customer publicCustomer = customerService.findPublicCustomer(tenantId, tenantId);
        Assert.assertNotNull(publicCustomer);

        edgeImitator.expectMessageAmount(1);
        CalculatedField savedCalculatedField = doPost("/api/calculatedField",
                createSimpleCalculatedField(publicCustomer.getId(), new SimpleCalculatedFieldConfiguration()), CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        CalculatedField calculatedFieldFromMsg = toCalculatedField(verifySingleCalculatedFieldMsg(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE, savedCalculatedField));
        Assert.assertEquals(publicCustomer.getId(), calculatedFieldFromMsg.getEntityId());
    }

    @Test
    public void testPublicCustomerOfCustomerCalculatedField_sentToOwnerHierarchyEdges() throws Exception {
        edgeImitator.expectMessageAmount(1);
        Customer customer = saveCustomer("Edge CF Public Owner Customer", null);
        Assert.assertFalse(edgeImitator.waitForMessages(1));

        changeEdgeOwnerFromTenantToCustomer(customer, 0);

        // the customer's public customer is held by the edges of its owner; let its own sync messages pass first
        edgeImitator.expectMessageAmount(100);
        Customer publicCustomer = customerService.findOrCreatePublicCustomer(tenantId, customer.getId());
        Assert.assertTrue(publicCustomer.isPublic());
        Assert.assertFalse(edgeImitator.waitForMessages(2));

        edgeImitator.expectMessageAmount(1);
        CalculatedField savedCalculatedField = doPost("/api/calculatedField",
                createSimpleCalculatedField(publicCustomer.getId(), new SimpleCalculatedFieldConfiguration()), CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        CalculatedField calculatedFieldFromMsg = toCalculatedField(verifySingleCalculatedFieldMsg(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE, savedCalculatedField));
        Assert.assertEquals(publicCustomer.getId(), calculatedFieldFromMsg.getEntityId());
    }

    @Test
    public void testSendCalculatedFieldToCloud() throws Exception {
        Device savedDevice = saveDeviceOnCloudAndVerifyDeliveryToEdge();

        // create calculatedField
        SimpleCalculatedFieldConfiguration config = new SimpleCalculatedFieldConfiguration();
        CalculatedField calculatedField = createSimpleCalculatedField(savedDevice.getId(), config);
        UUID uuid = Uuids.timeBased();
        UplinkMsg uplinkMsg = getUplinkMsg(uuid, calculatedField, UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE);

        checkCalculatedFieldOnCloud(uplinkMsg, uuid, calculatedField.getName());
    }

    @Test
    public void testSendCalculatedFieldToCloudSavesItUnderEdgeTenant() throws Exception {
        Device savedDevice = saveDeviceOnCloudAndVerifyDeliveryToEdge();

        SimpleCalculatedFieldConfiguration config = new SimpleCalculatedFieldConfiguration();
        CalculatedField calculatedField = createSimpleCalculatedField(savedDevice.getId(), config);
        calculatedField.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        UUID uuid = Uuids.timeBased();
        UplinkMsg uplinkMsg = getUplinkMsg(uuid, calculatedField, UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE);

        checkCalculatedFieldOnCloud(uplinkMsg, uuid, calculatedField.getName());

        CalculatedField calculatedFieldFromCloud = doGet("/api/calculatedField/" + uuid, CalculatedField.class);
        Assert.assertEquals(tenantId, calculatedFieldFromCloud.getTenantId());
    }

    @Test
    public void testSendCalculatedFieldWithOtherTenantReferenceToCloud() throws Exception {
        Device savedDevice = saveDeviceOnCloudAndVerifyDeliveryToEdge();

        SimpleCalculatedFieldConfiguration config = new SimpleCalculatedFieldConfiguration();
        CalculatedField calculatedField = createSimpleCalculatedField(savedDevice.getId(), config);
        config.getArguments().get("T").setRefEntityId(TenantId.fromUUID(UUID.randomUUID()));
        UUID uuid = Uuids.timeBased();
        UplinkMsg uplinkMsg = getUplinkMsg(uuid, calculatedField, UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE);

        edgeImitator.expectResponsesAmount(1);
        edgeImitator.sendUplinkMsg(uplinkMsg);
        Assert.assertTrue(edgeImitator.waitForResponses());

        Assert.assertFalse(edgeImitator.getLatestResponseMsg().getSuccess());
        doGet("/api/calculatedField/" + uuid).andExpect(status().isNotFound());
    }

    @Test
    public void testSendCalculatedFieldRequestToCloud() throws Exception {
        Device savedDevice = saveDeviceOnCloudAndVerifyDeliveryToEdge();

        // create calculatedField
        SimpleCalculatedFieldConfiguration config = new SimpleCalculatedFieldConfiguration();
        CalculatedField calculatedField = createSimpleCalculatedField(savedDevice.getId(), config);

        edgeImitator.expectMessageAmount(1);
        CalculatedField savedCalculatedField = doPost("/api/calculatedField", calculatedField, CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        UplinkMsg.Builder uplinkMsgBuilder = UplinkMsg.newBuilder();
        CalculatedFieldRequestMsg.Builder calculatedFieldRequestMsgBuilder = CalculatedFieldRequestMsg.newBuilder();
        calculatedFieldRequestMsgBuilder.setEntityIdMSB(savedDevice.getId().getId().getMostSignificantBits());
        calculatedFieldRequestMsgBuilder.setEntityIdLSB(savedDevice.getId().getId().getLeastSignificantBits());
        calculatedFieldRequestMsgBuilder.setEntityType(savedDevice.getId().getEntityType().name());
        testAutoGeneratedCodeByProtobuf(calculatedFieldRequestMsgBuilder);

        uplinkMsgBuilder.addCalculatedFieldRequestMsg(calculatedFieldRequestMsgBuilder.build());
        testAutoGeneratedCodeByProtobuf(uplinkMsgBuilder);

        edgeImitator.expectResponsesAmount(1);
        edgeImitator.expectMessageAmount(1);
        edgeImitator.sendUplinkMsg(uplinkMsgBuilder.build());
        Assert.assertTrue(edgeImitator.waitForResponses());
        Assert.assertTrue(edgeImitator.waitForMessages());

        AbstractMessage latestMessage = edgeImitator.getLatestMessage();
        Assert.assertTrue(latestMessage instanceof CalculatedFieldUpdateMsg);
        CalculatedFieldUpdateMsg calculatedFieldUpdateMsg = (CalculatedFieldUpdateMsg) latestMessage;
        CalculatedField calculatedFieldFromEdge = JacksonUtil.fromString(calculatedFieldUpdateMsg.getEntity(), CalculatedField.class, true);
        Assert.assertNotNull(calculatedFieldFromEdge);
        compareHasVersionEntities(savedCalculatedField, calculatedFieldFromEdge);
        Assert.assertEquals(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE, calculatedFieldUpdateMsg.getMsgType());
    }

    @Test
    public void testUpdateCalculatedFieldNameOnCloud() throws Exception {
        Device savedDevice = saveDeviceOnCloudAndVerifyDeliveryToEdge();

        // create calculatedField
        SimpleCalculatedFieldConfiguration config = new SimpleCalculatedFieldConfiguration();
        CalculatedField calculatedField = createSimpleCalculatedField(savedDevice.getId(), config);
        UUID uuid = Uuids.timeBased();
        UplinkMsg uplinkMsg = getUplinkMsg(uuid, calculatedField, UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE);

        checkCalculatedFieldOnCloud(uplinkMsg, uuid, calculatedField.getName());

        calculatedField.setName(UPDATED_CF_NAME);
        UplinkMsg updatedUplinkMsg = getUplinkMsg(uuid, calculatedField, UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE);

        checkCalculatedFieldOnCloud(updatedUplinkMsg, uuid, calculatedField.getName());
    }

    @Test
    public void testCalculatedFieldToCloudWithNameThatAlreadyExistsOnCloud() throws Exception {
        Device savedDevice = saveDeviceOnCloudAndVerifyDeliveryToEdge();

        // create calculatedField
        SimpleCalculatedFieldConfiguration config = new SimpleCalculatedFieldConfiguration();
        CalculatedField calculatedField = createSimpleCalculatedField(savedDevice.getId(), config);

        edgeImitator.expectMessageAmount(1);
        CalculatedField savedCalculatedField = doPost("/api/calculatedField", calculatedField, CalculatedField.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        UUID uuid = Uuids.timeBased();

        UplinkMsg uplinkMsg = getUplinkMsg(uuid, calculatedField, UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE);

        edgeImitator.expectResponsesAmount(1);
        edgeImitator.expectMessageAmount(1);

        edgeImitator.sendUplinkMsg(uplinkMsg);

        Assert.assertTrue(edgeImitator.waitForResponses());
        Assert.assertTrue(edgeImitator.waitForMessages());

        Optional<CalculatedFieldUpdateMsg> calculatedFieldUpdateMsgOpt = edgeImitator.findMessageByType(CalculatedFieldUpdateMsg.class);
        Assert.assertTrue(calculatedFieldUpdateMsgOpt.isPresent());
        CalculatedFieldUpdateMsg latestCalculatedFieldUpdateMsg = calculatedFieldUpdateMsgOpt.get();
        CalculatedField calculatedFieldFromMsg = JacksonUtil.fromString(latestCalculatedFieldUpdateMsg.getEntity(), CalculatedField.class, true);
        Assert.assertNotNull(calculatedFieldFromMsg);
        Assert.assertNotEquals(DEFAULT_CF_NAME, calculatedFieldFromMsg.getName());

        Assert.assertNotEquals(savedCalculatedField.getUuidId(), uuid);

        CalculatedField calculatedFieldFromCloud = doGet("/api/calculatedField/" + uuid, CalculatedField.class);
        Assert.assertNotNull(calculatedFieldFromCloud);
        Assert.assertNotEquals(DEFAULT_CF_NAME, calculatedFieldFromCloud.getName());
    }

    private CalculatedFieldUpdateMsg verifySingleCalculatedFieldMsg(UpdateMsgType expectedMsgType, CalculatedField expectedCalculatedField) {
        List<CalculatedFieldUpdateMsg> calculatedFieldUpdateMsgs = edgeImitator.findAllMessagesByType(CalculatedFieldUpdateMsg.class);
        Assert.assertEquals(1, calculatedFieldUpdateMsgs.size());
        CalculatedFieldUpdateMsg calculatedFieldUpdateMsg = calculatedFieldUpdateMsgs.get(0);
        Assert.assertEquals(expectedMsgType, calculatedFieldUpdateMsg.getMsgType());
        Assert.assertEquals(expectedCalculatedField.getUuidId().getMostSignificantBits(), calculatedFieldUpdateMsg.getIdMSB());
        Assert.assertEquals(expectedCalculatedField.getUuidId().getLeastSignificantBits(), calculatedFieldUpdateMsg.getIdLSB());
        return calculatedFieldUpdateMsg;
    }

    private CalculatedField toCalculatedField(CalculatedFieldUpdateMsg calculatedFieldUpdateMsg) {
        CalculatedField calculatedField = JacksonUtil.fromString(calculatedFieldUpdateMsg.getEntity(), CalculatedField.class, true);
        Assert.assertNotNull(calculatedField);
        return calculatedField;
    }

    private CalculatedField createSimpleCalculatedField(EntityId entityId, SimpleCalculatedFieldConfiguration config) {
        CalculatedField calculatedField = new CalculatedField();
        calculatedField.setEntityId(entityId);
        calculatedField.setTenantId(tenantId);
        calculatedField.setType(CalculatedFieldType.SIMPLE);
        calculatedField.setName(DEFAULT_CF_NAME);
        calculatedField.setDebugSettings(DebugSettings.all());

        Argument argument = new Argument();
        ReferencedEntityKey refEntityKey = new ReferencedEntityKey("temperature", ArgumentType.TS_LATEST, null);
        argument.setRefEntityKey(refEntityKey);
        argument.setDefaultValue("12"); // not used because real telemetry value in db is present
        config.setArguments(Map.of("T", argument));

        config.setExpression("(T * 9/5) + 32");

        TimeSeriesOutput output = new TimeSeriesOutput();
        output.setName("fahrenheitTemp");
        output.setDecimalsByDefault(2);
        config.setOutput(output);

        calculatedField.setConfiguration(config);
        calculatedField.setAdditionalInfo(JacksonUtil.newObjectNode());

        return calculatedField;
    }

    private UplinkMsg getUplinkMsg(UUID uuid, CalculatedField calculatedField, UpdateMsgType updateMsgType) throws InvalidProtocolBufferException {
        UplinkMsg.Builder uplinkMsgBuilder = UplinkMsg.newBuilder();
        CalculatedFieldUpdateMsg.Builder calculatedFieldUpdateMsgBuilder = CalculatedFieldUpdateMsg.newBuilder();
        calculatedFieldUpdateMsgBuilder.setIdMSB(uuid.getMostSignificantBits());
        calculatedFieldUpdateMsgBuilder.setIdLSB(uuid.getLeastSignificantBits());
        calculatedFieldUpdateMsgBuilder.setEntity(JacksonUtil.toString(calculatedField));
        calculatedFieldUpdateMsgBuilder.setMsgType(updateMsgType);
        testAutoGeneratedCodeByProtobuf(calculatedFieldUpdateMsgBuilder);
        uplinkMsgBuilder.addCalculatedFieldUpdateMsg(calculatedFieldUpdateMsgBuilder.build());

        testAutoGeneratedCodeByProtobuf(uplinkMsgBuilder);

        return uplinkMsgBuilder.build();
    }

    private void checkCalculatedFieldOnCloud(UplinkMsg uplinkMsg, UUID uuid, String resourceTitle) throws Exception {
        edgeImitator.expectResponsesAmount(1);
        edgeImitator.sendUplinkMsg(uplinkMsg);

        Assert.assertTrue(edgeImitator.waitForResponses());

        UplinkResponseMsg latestResponseMsg = edgeImitator.getLatestResponseMsg();
        Assert.assertTrue(latestResponseMsg.getSuccess());

        CalculatedField calculatedField = doGet("/api/calculatedField/" + uuid, CalculatedField.class);
        Assert.assertNotNull(calculatedField);
        Assert.assertEquals(resourceTitle, calculatedField.getName());
        Assert.assertEquals(JacksonUtil.newObjectNode(), calculatedField.getAdditionalInfo());
    }

    @Test
    public void testSendCalculatedFieldForEntityOfDifferentTenantToCloud() throws Exception {
        Device device = saveDifferentTenantDevice();
        CalculatedField calculatedField = createSimpleCalculatedField(device.getId(), new SimpleCalculatedFieldConfiguration());
        calculatedField.setId(new CalculatedFieldId(Uuids.timeBased()));
        sendUplinkMsgAndWaitForResponse(uplinkMsgBuilder -> uplinkMsgBuilder.addCalculatedFieldUpdateMsg(
                EdgeMsgConstructorUtils.constructCalculatedFieldUpdatedMsg(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE, calculatedField)));

        Assert.assertNull(calculatedFieldService.findById(tenantId, calculatedField.getId()));
    }

    @Test
    public void testSendCalculatedFieldDeleteForCalculatedFieldOfDifferentTenantToCloud() throws Exception {
        Device device = saveDifferentTenantDevice();
        CalculatedField calculatedField = createSimpleCalculatedField(device.getId(), new SimpleCalculatedFieldConfiguration());
        calculatedField.setTenantId(differentTenantId);
        loginDifferentTenant();
        CalculatedField savedCalculatedField = doPost("/api/calculatedField", calculatedField, CalculatedField.class);
        loginTenantAdmin();

        sendUplinkMsgAndWaitForResponse(uplinkMsgBuilder -> uplinkMsgBuilder.addCalculatedFieldUpdateMsg(
                EdgeMsgConstructorUtils.constructCalculatedFieldDeleteMsg(savedCalculatedField.getId())));

        Assert.assertNotNull(calculatedFieldService.findById(differentTenantId, savedCalculatedField.getId()));
    }

}
