// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.msg.TbMsgType;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.TbMsgMetaData;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.service.ruleengine.RuleEngineCallService;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
public class RuleEngineControllerTest extends AbstractControllerTest {

    private final String REQUEST_BODY = "{\"request\":\"download\"}";
    private final String RESPONSE_BODY = "{\"response\":\"downloadOk\"}";

    @MockitoSpyBean
    private RuleEngineCallService ruleEngineCallService;

    @Test
    public void testHandleRuleEngineRequestWithMsgOriginatorUser() throws Exception {
        loginSysAdmin();
        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(currentUserId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        JsonNode apiResponse = doPostAsyncWithTypedResponse("/api/rule-engine/", REQUEST_BODY, new TypeReference<>() {
        }, status().isOk());

        assertThat(JacksonUtil.toString(apiResponse)).isEqualTo(RESPONSE_BODY);
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(TenantId.SYS_TENANT_ID), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        TbMsg requestMsgCaptorValue = requestMsgCaptor.getValue();
        assertThat(requestMsgCaptorValue.getData()).isEqualTo(REQUEST_BODY);
        assertThat(requestMsgCaptorValue.getType()).isEqualTo(TbMsgType.REST_API_REQUEST.name());
        assertThat(requestMsgCaptorValue.getOriginator()).isEqualTo(currentUserId);
        assertThat(requestMsgCaptorValue.getCustomerId()).isNull();
        checkMetadataProperties(requestMsgCaptorValue.getMetaData());
        testLogEntityAction(null, currentUserId, TenantId.SYS_TENANT_ID, new CustomerId(EntityId.NULL_UUID), currentUserId,
                SYS_ADMIN_EMAIL, ActionType.REST_API_RULE_ENGINE_CALL, 1, REQUEST_BODY, RESPONSE_BODY);
    }

    @Test
    public void testHandleRuleEngineRequestWithMsgOriginatorDevice() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Test", "123");
        DeviceId deviceId = device.getId();
        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        JsonNode apiResponse = doPostAsyncWithTypedResponse("/api/rule-engine/DEVICE/" + deviceId.getId(), REQUEST_BODY, new TypeReference<>() {
        }, status().isOk());

        assertThat(JacksonUtil.toString(apiResponse)).isEqualTo(RESPONSE_BODY);
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        TbMsg requestMsgCaptorValue = requestMsgCaptor.getValue();
        assertThat(requestMsgCaptorValue.getData()).isEqualTo(REQUEST_BODY);
        assertThat(requestMsgCaptorValue.getType()).isEqualTo(TbMsgType.REST_API_REQUEST.name());
        assertThat(requestMsgCaptorValue.getOriginator()).isEqualTo(deviceId);
        assertThat(requestMsgCaptorValue.getCustomerId()).isNull();
        checkMetadataProperties(requestMsgCaptorValue.getMetaData());
        testLogEntityAction(null, deviceId, tenantId, new CustomerId(EntityId.NULL_UUID), tenantAdminUserId,
                TENANT_ADMIN_EMAIL, ActionType.REST_API_RULE_ENGINE_CALL, 1, REQUEST_BODY, RESPONSE_BODY);
    }

    @Test
    public void testHandleRuleEngineRequestWithMsgOriginatorDeviceAndSpecifiedTimeout() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Test", "123");
        DeviceId deviceId = device.getId();
        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        JsonNode apiResponse = doPostAsyncWithTypedResponse("/api/rule-engine/DEVICE/" + deviceId.getId() + "/15000", REQUEST_BODY, new TypeReference<>() {
        }, status().isOk());

        assertThat(JacksonUtil.toString(apiResponse)).isEqualTo(RESPONSE_BODY);
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        TbMsg requestMsgCaptorValue = requestMsgCaptor.getValue();
        assertThat(requestMsgCaptorValue.getData()).isEqualTo(REQUEST_BODY);
        assertThat(requestMsgCaptorValue.getType()).isEqualTo(TbMsgType.REST_API_REQUEST.name());
        assertThat(requestMsgCaptorValue.getOriginator()).isEqualTo(deviceId);
        assertThat(requestMsgCaptorValue.getCustomerId()).isNull();
        checkMetadataProperties(requestMsgCaptorValue.getMetaData());
        testLogEntityAction(null, deviceId, tenantId, new CustomerId(EntityId.NULL_UUID), tenantAdminUserId,
                TENANT_ADMIN_EMAIL, ActionType.REST_API_RULE_ENGINE_CALL, 1, REQUEST_BODY, RESPONSE_BODY);
    }

    @Test
    public void testHandleRuleEngineRequestWithMsgOriginatorDeviceAndResponseIsNull() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Test", "123");
        DeviceId deviceId = device.getId();
        mockRestApiCallToRuleEngine(null);

        doPostAsync("/api/rule-engine/DEVICE/" + deviceId.getId() + "/15000", REQUEST_BODY, String.class, status().isRequestTimeout());

        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        TbMsg requestMsgCaptorValue = requestMsgCaptor.getValue();
        assertThat(requestMsgCaptorValue.getData()).isEqualTo(REQUEST_BODY);
        assertThat(requestMsgCaptorValue.getType()).isEqualTo(TbMsgType.REST_API_REQUEST.name());
        assertThat(requestMsgCaptorValue.getOriginator()).isEqualTo(deviceId);
        assertThat(requestMsgCaptorValue.getCustomerId()).isNull();
        checkMetadataProperties(requestMsgCaptorValue.getMetaData());
        Exception exception = new TimeoutException("Processing timeout detected!");
        testLogEntityActionError(deviceId, tenantId, new CustomerId(EntityId.NULL_UUID), tenantAdminUserId,
                TENANT_ADMIN_EMAIL, ActionType.REST_API_RULE_ENGINE_CALL, exception, REQUEST_BODY, "");
    }

    @Test
    public void testHandleRuleEngineRequestWithMsgOriginatorDeviceAndSpecifiedQueue() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Test", "123");
        DeviceId deviceId = device.getId();
        TbMsg responseMsg = TbMsg.newMsg()
                .queueName(DataConstants.HP_QUEUE_NAME)
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        JsonNode apiResponse = doPostAsyncWithTypedResponse("/api/rule-engine/DEVICE/" + deviceId.getId() + "/HighPriority/1000", REQUEST_BODY, new TypeReference<>() {
        }, status().isOk());

        assertThat(JacksonUtil.toString(apiResponse)).isEqualTo(RESPONSE_BODY);
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(true), any(Consumer.class));
        TbMsg requestMsgCaptorValue = requestMsgCaptor.getValue();
        assertThat(requestMsgCaptorValue.getData()).isEqualTo(REQUEST_BODY);
        assertThat(requestMsgCaptorValue.getType()).isEqualTo(TbMsgType.REST_API_REQUEST.name());
        assertThat(requestMsgCaptorValue.getQueueName()).isEqualTo(DataConstants.HP_QUEUE_NAME);
        assertThat(requestMsgCaptorValue.getOriginator()).isEqualTo(deviceId);
        assertThat(requestMsgCaptorValue.getCustomerId()).isNull();
        checkMetadataProperties(requestMsgCaptorValue.getMetaData());
        testLogEntityAction(null, deviceId, tenantId, new CustomerId(EntityId.NULL_UUID), tenantAdminUserId,
                TENANT_ADMIN_EMAIL, ActionType.REST_API_RULE_ENGINE_CALL, 1, REQUEST_BODY, RESPONSE_BODY);
    }

    @Test
    public void testHandleRuleEngineRequestWithInvalidRequestBody() throws Exception {
        loginSysAdmin();

        doPost("/api/rule-engine/", (Object) "@")
                .andExpect(status().isBadRequest())
                .andExpect(statusReason(containsString("Invalid request body")));

        verifyNoInteractions(ruleEngineCallService);
    }

    @Test
    public void testHandleRuleEngineRequestWithAuthorityCustomerUser() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Test", "123");
        DeviceId deviceId = device.getId();
        doPost("/api/owner/CUSTOMER/" + customerId.getId() + "/DEVICE/" + deviceId.getId());
        loginCustomerAdminUser();

        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .customerId(customerId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        JsonNode apiResponse = doPostAsyncWithTypedResponse("/api/rule-engine/DEVICE/" + deviceId.getId(), REQUEST_BODY, new TypeReference<>() {
        }, status().isOk());

        assertThat(JacksonUtil.toString(apiResponse)).isEqualTo(RESPONSE_BODY);
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        TbMsg requestMsgCaptorValue = requestMsgCaptor.getValue();
        assertThat(requestMsgCaptorValue.getData()).isEqualTo(REQUEST_BODY);
        assertThat(requestMsgCaptorValue.getType()).isEqualTo(TbMsgType.REST_API_REQUEST.name());
        assertThat(requestMsgCaptorValue.getOriginator()).isEqualTo(deviceId);
        assertThat(requestMsgCaptorValue.getCustomerId()).isEqualTo(customerId);
        checkMetadataProperties(requestMsgCaptorValue.getMetaData());
        testLogEntityAction(null, deviceId, tenantId, customerId, customerAdminUserId, CUSTOMER_ADMIN_EMAIL,
                ActionType.REST_API_RULE_ENGINE_CALL, 1, REQUEST_BODY, RESPONSE_BODY);
    }

    @Test
    public void testHandleRuleEngineRequestWithoutPermission() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("test", "123");
        loginCustomerUser();

        doPostAsync("/api/rule-engine/DEVICE/" + device.getId().getId(), (Object) REQUEST_BODY, -1L)
                .andExpect(status().isForbidden())
                .andExpect(content().string("You don't have permission to perform 'RULE_ENGINE_CALL' operation with DEVICE 'test'!"));

        verifyNoInteractions(ruleEngineCallService);
    }

    @Test
    public void testHandleRuleEngineRequestWithRuleEngineCallPermissionOnly() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Rule engine call target", "123");
        DeviceId deviceId = device.getId();
        loginAsRestrictedTenantAdmin(tenantId, Map.of(Resource.DEVICE, List.of(Operation.READ, Operation.RULE_ENGINE_CALL)));
        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        JsonNode apiResponse = doPostAsyncWithTypedResponse("/api/rule-engine/DEVICE/" + deviceId.getId(), REQUEST_BODY, new TypeReference<>() {
        }, status().isOk());

        assertThat(JacksonUtil.toString(apiResponse)).isEqualTo(RESPONSE_BODY);
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        assertThat(requestMsgCaptor.getValue().getOriginator()).isEqualTo(deviceId);

        // RULE_ENGINE_CALL does not allow editing the originator itself
        device.setLabel("changed by a rule engine caller");
        doPost("/api/device", device).andExpect(status().isForbidden());
    }

    @Test
    public void testHandleRuleEngineRequestWithWritePermissionIsStillAllowed() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Write only target", "123");
        DeviceId deviceId = device.getId();
        loginAsRestrictedTenantAdmin(tenantId, Map.of(Resource.DEVICE, List.of(Operation.READ, Operation.WRITE)));
        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        doPostAsyncWithTypedResponse("/api/rule-engine/DEVICE/" + deviceId.getId(), REQUEST_BODY, new TypeReference<JsonNode>() {
        }, status().isOk());

        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), any(TbMsg.class), eq(false), any(Consumer.class));
    }

    @Test
    public void testHandleRuleEngineRequestWithNeitherRuleEngineCallNorWriteIsForbidden() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Read only target", "123");
        loginAsRestrictedTenantAdmin(tenantId, Map.of(Resource.DEVICE, List.of(Operation.READ, Operation.WRITE_ATTRIBUTES)));

        doPostAsync("/api/rule-engine/DEVICE/" + device.getId().getId(), (Object) REQUEST_BODY, -1L)
                .andExpect(status().isForbidden())
                .andExpect(content().string("You don't have permission to perform 'RULE_ENGINE_CALL' operation with DEVICE 'Read only target'!"));

        verifyNoInteractions(ruleEngineCallService);
    }

    @Test
    public void testHandleRuleEngineRequestWithRuleEngineCallGrantedByGroupRole() throws Exception {
        loginTenantAdmin();
        Asset asset = new Asset();
        asset.setName("Permission asset");
        asset = doPost("/api/asset", asset, Asset.class);
        doPost("/api/owner/CUSTOMER/" + customerId.getId() + "/ASSET/" + asset.getId().getId()).andExpect(status().isOk());

        EntityGroup assetGroup = new EntityGroup();
        assetGroup.setName("Permission assets");
        assetGroup.setType(EntityType.ASSET);
        assetGroup.setOwnerId(customerId);
        assetGroup = doPost("/api/entityGroup", assetGroup, EntityGroup.class);
        doPost("/api/entityGroup/" + assetGroup.getId() + "/addEntities", List.of(asset.getId().getId().toString())).andExpect(status().isOk());

        EntityGroup userGroup = new EntityGroup();
        userGroup.setName("Rule engine callers");
        userGroup.setType(EntityType.USER);
        userGroup.setOwnerId(customerId);
        userGroup = doPost("/api/entityGroup", userGroup, EntityGroup.class);

        Role groupRole = createGroupRole(customerId, "Rule engine caller", List.of(Operation.READ, Operation.RULE_ENGINE_CALL));
        createGroupPermission(userGroup.getId(), groupRole.getId(), assetGroup.getId(), EntityType.ASSET);

        User caller = new User();
        caller.setAuthority(Authority.CUSTOMER_USER);
        caller.setTenantId(tenantId);
        caller.setCustomerId(customerId);
        caller.setEmail("rule-engine-caller@thingsboard.org");
        createUser(caller, "caller", userGroup.getId());
        login("rule-engine-caller@thingsboard.org", "caller");

        AssetId assetId = asset.getId();
        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(assetId)
                .customerId(customerId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        doPostAsyncWithTypedResponse("/api/rule-engine/ASSET/" + assetId.getId(), REQUEST_BODY, new TypeReference<JsonNode>() {
        }, status().isOk());
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        assertThat(requestMsgCaptor.getValue().getOriginator()).isEqualTo(assetId);

        // the group role grants no WRITE: the asset's profile, name and relations stay out of reach
        asset.setName("Renamed by a rule engine caller");
        doPost("/api/asset", asset).andExpect(status().isForbidden());
    }

    @Test
    public void testRuleEngineCallIsCheckedForEveryOriginatorType() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Originator device", "123");
        Asset asset = new Asset();
        asset.setName("Originator asset");
        asset = doPost("/api/asset", asset, Asset.class);
        Map<Resource, EntityId> originators = Map.of(
                Resource.DEVICE, device.getId(),
                Resource.ASSET, asset.getId(),
                Resource.CUSTOMER, customerId,
                Resource.TENANT, tenantId,
                Resource.USER, tenantAdminUserId,
                Resource.DEVICE_PROFILE, device.getDeviceProfileId(),
                Resource.ASSET_PROFILE, asset.getAssetProfileId());
        mockRestApiCallToRuleEngine(replyMsg(device.getId()));

        for (Map.Entry<Resource, EntityId> originator : originators.entrySet()) {
            String url = "/api/rule-engine/" + originator.getValue().getEntityType() + "/" + originator.getValue().getId();
            loginAsTenantAdminWith(Map.of(originator.getKey(), List.of(Operation.READ, Operation.RULE_ENGINE_CALL)));
            doPostAsyncWithTypedResponse(url, REQUEST_BODY, new TypeReference<JsonNode>() {
            }, status().isOk());

            loginAsTenantAdminWith(Map.of(originator.getKey(), List.of(Operation.READ)));
            doPostAsync(url, (Object) REQUEST_BODY, -1L).andExpect(status().isForbidden());
        }
    }

    @Test
    public void testRuleEngineCallGrantedOnAllResources() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("All resources target", "123");
        mockRestApiCallToRuleEngine(replyMsg(device.getId()));
        loginAsTenantAdminWith(Map.of(Resource.ALL, List.of(Operation.READ, Operation.RULE_ENGINE_CALL)));

        doPostAsyncWithTypedResponse("/api/rule-engine/DEVICE/" + device.getId().getId(), REQUEST_BODY, new TypeReference<JsonNode>() {
        }, status().isOk());
    }

    @Test
    public void testRuleEngineCallWithTheCallingUserAsOriginator() throws Exception {
        loginTenantAdmin();
        mockRestApiCallToRuleEngine(replyMsg(tenantAdminUserId));
        loginAsTenantAdminWith(Map.of(Resource.USER, List.of(Operation.READ, Operation.RULE_ENGINE_CALL)));
        doPostAsyncWithTypedResponse("/api/rule-engine/", REQUEST_BODY, new TypeReference<JsonNode>() {
        }, status().isOk());

        loginAsTenantAdminWith(Map.of(Resource.USER, List.of(Operation.READ)));
        doPostAsync("/api/rule-engine/", (Object) REQUEST_BODY, -1L).andExpect(status().isForbidden());
    }

    @Test
    public void testRuleEngineCallWithTimeoutAndQueueVariants() throws Exception {
        loginTenantAdmin();
        Device device = createDevice("Variants target", "123");
        mockRestApiCallToRuleEngine(replyMsg(device.getId()));
        loginAsTenantAdminWith(Map.of(Resource.DEVICE, List.of(Operation.READ, Operation.RULE_ENGINE_CALL)));

        String url = "/api/rule-engine/DEVICE/" + device.getId().getId();
        doPostAsyncWithTypedResponse(url + "/15000", REQUEST_BODY, new TypeReference<JsonNode>() {
        }, status().isOk());
        doPostAsyncWithTypedResponse(url + "/HighPriority/15000", REQUEST_BODY, new TypeReference<JsonNode>() {
        }, status().isOk());
    }

    // An entity group as originator: its resource doesn't offer RULE_ENGINE_CALL, so WRITE on the group (the fallback)
    // is what allows the call, as before RULE_ENGINE_CALL existed
    @Test
    public void testRuleEngineCallWithEntityGroupOriginatorFallsBackToWrite() throws Exception {
        loginTenantAdmin();
        EntityGroup deviceGroup = new EntityGroup();
        deviceGroup.setName("Rule engine originator group");
        deviceGroup.setType(EntityType.DEVICE);
        deviceGroup.setOwnerId(tenantId);
        deviceGroup = doPost("/api/entityGroup", deviceGroup, EntityGroup.class);
        mockRestApiCallToRuleEngine(replyMsg(deviceGroup.getId()));
        String url = "/api/rule-engine/ENTITY_GROUP/" + deviceGroup.getId().getId();

        loginAsTenantAdminWith(Map.of(Resource.DEVICE_GROUP, List.of(Operation.READ, Operation.WRITE)));
        doPostAsyncWithTypedResponse(url, REQUEST_BODY, new TypeReference<JsonNode>() {
        }, status().isOk());

        loginAsTenantAdminWith(Map.of(Resource.DEVICE_GROUP, List.of(Operation.READ)));
        doPostAsync(url, (Object) REQUEST_BODY, -1L)
                .andExpect(status().isForbidden())
                .andExpect(content().string(containsString("RULE_ENGINE_CALL")));
    }

    // Logs in as a fresh tenant admin whose permissions are exactly the given ones (created by the tenant admin)
    private void loginAsTenantAdminWith(Map<Resource, List<Operation>> permissions) throws Exception {
        loginTenantAdmin();
        loginAsRestrictedTenantAdmin(tenantId, permissions);
    }

    private TbMsg replyMsg(EntityId originator) {
        return TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(originator)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
    }

    @Test
    public void testHandleRuleEngineRequestRequiresPermissionOverReportUser() throws Exception {
        loginCustomerAdminUser();

        doPost("/api/rule-engine/", (Object) reportRequestBody(tenantAdminUserId))
                .andExpect(status().isForbidden());
        doPost("/api/rule-engine/", (Object) reportConfigRequestBody(tenantAdminUserId))
                .andExpect(status().isForbidden());
        verifyNoInteractions(ruleEngineCallService);

        TbMsg responseMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(customerAdminUserId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(RESPONSE_BODY)
                .build();
        mockRestApiCallToRuleEngine(responseMsg);

        String ownReportRequestBody = reportRequestBody(customerAdminUserId);
        doPostAsyncWithTypedResponse("/api/rule-engine/", ownReportRequestBody, new TypeReference<JsonNode>() {
        }, status().isOk());
        ArgumentCaptor<TbMsg> requestMsgCaptor = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineCallService).processRestApiCallToRuleEngine(eq(tenantId), any(UUID.class), requestMsgCaptor.capture(), eq(false), any(Consumer.class));
        assertThat(requestMsgCaptor.getValue().getData()).isEqualTo(ownReportRequestBody);
    }

    @Test
    public void testHandleRuleEngineRequestUnauthorized() throws Exception {
        doPost("/api/rule-engine/", (Object) REQUEST_BODY)
                .andExpect(status().isUnauthorized())
                .andExpect(statusReason(containsString("Authentication failed")));
    }

    private String reportRequestBody(UserId userId) {
        return "{\"reportConfig\":{\"userId\":\"" + userId.getId() + "\"}}";
    }

    private String reportConfigRequestBody(UserId userId) {
        return "{\"userId\":{\"id\":\"" + userId.getId() + "\"}}";
    }

    private void mockRestApiCallToRuleEngine(TbMsg responseMsg) {
        doAnswer(invocation -> {
            Consumer<TbMsg> consumer = invocation.getArgument(4);
            consumer.accept(responseMsg);
            return null;
        }).when(ruleEngineCallService).processRestApiCallToRuleEngine(any(TenantId.class), any(UUID.class), any(TbMsg.class), anyBoolean(), any(Consumer.class));
    }

    public void checkMetadataProperties(TbMsgMetaData metaData) {
        Map<String, String> data = metaData.getData();
        assertThat(data).containsKeys("serviceId", "requestUUID", "expirationTime");
    }
}
