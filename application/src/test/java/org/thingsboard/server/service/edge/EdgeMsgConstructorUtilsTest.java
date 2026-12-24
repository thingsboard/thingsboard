// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.edge;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.action.TbChangeOwnerNode;
import org.thingsboard.rule.engine.action.TbSaveToCustomCassandraTableNode;
import org.thingsboard.rule.engine.api.NodeConfiguration;
import org.thingsboard.rule.engine.api.TbNode;
import org.thingsboard.rule.engine.aws.lambda.TbAwsLambdaNode;
import org.thingsboard.rule.engine.filter.TbCheckRelationNode;
import org.thingsboard.rule.engine.flow.TbAckNode;
import org.thingsboard.rule.engine.math.TbMathNode;
import org.thingsboard.rule.engine.metadata.CalculateDeltaNode;
import org.thingsboard.rule.engine.metadata.TbGetTelemetryNode;
import org.thingsboard.rule.engine.rest.TbSendRestApiCallReplyNode;
import org.thingsboard.rule.engine.telemetry.TbCalculatedFieldsNode;
import org.thingsboard.rule.engine.telemetry.TbMsgAttributesNode;
import org.thingsboard.rule.engine.telemetry.TbMsgTimeseriesNode;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EntityView;
import org.thingsboard.server.common.data.Tenant;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.asset.AssetProfile;
import org.thingsboard.server.common.data.converter.Converter;
import org.thingsboard.server.common.data.edge.Edge;
import org.thingsboard.server.common.data.edge.EdgeEvent;
import org.thingsboard.server.common.data.edge.EdgeEventActionType;
import org.thingsboard.server.common.data.edge.EdgeEventType;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.id.AssetProfileId;
import org.thingsboard.server.common.data.id.ConverterId;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DashboardId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EdgeId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.EntityViewId;
import org.thingsboard.server.common.data.id.IntegrationId;
import org.thingsboard.server.common.data.id.ReportTemplateId;
import org.thingsboard.server.common.data.id.RoleId;
import org.thingsboard.server.common.data.id.SchedulerEventId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.integration.Integration;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.report.ReportTemplate;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.role.RoleType;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainMetaData;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.common.data.scheduler.SchedulerEvent;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.UserCredentials;
import org.thingsboard.server.gen.edge.v1.EdgeConfiguration;
import org.thingsboard.server.gen.edge.v1.EdgeVersion;
import org.thingsboard.server.gen.edge.v1.UpdateMsgType;
import org.thingsboard.server.gen.edge.v1.UserCredentialsUpdateMsg;

import java.lang.reflect.Constructor;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.thingsboard.server.service.edge.EdgeMsgConstructorUtils.EXCLUDED_NODES_BY_EDGE_VERSION;
import static org.thingsboard.server.service.edge.EdgeMsgConstructorUtils.IGNORED_PARAMS_BY_EDGE_VERSION;

@Slf4j
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public class EdgeMsgConstructorUtilsTest {

    private static final int CONFIGURATION_VERSION = 5;

    static Stream<EdgeVersion> provideEdgeVersions() {
        return Stream.of(
                EdgeVersion.V_4_0_0,
                EdgeVersion.V_3_9_0,
                EdgeVersion.V_3_8_0,
                EdgeVersion.V_3_7_0
        );
    }

    private static final RuleChainMetaData RULE_CHAIN_META_DATA = new RuleChainMetaData();
    private static final List<TbNode> TEST_NODES =
            List.of(
                    new TbSaveToCustomCassandraTableNode(),
                    new TbMsgAttributesNode(),
                    new TbMsgTimeseriesNode(),
                    new TbChangeOwnerNode(),
                    new TbSendRestApiCallReplyNode(),
                    new TbAwsLambdaNode(),
                    new TbCalculatedFieldsNode(),

                    new TbMathNode(),
                    new CalculateDeltaNode(),
                    new TbAckNode(),
                    new TbCheckRelationNode(),
                    new TbGetTelemetryNode()
            );

    @BeforeAll
    static void setUp() {
        List<RuleNode> ruleNodes = TEST_NODES.stream()
                .map(node -> {
                    RuleNode ruleNode = new RuleNode();
                    ruleNode.setName(node.getClass().getName());
                    ruleNode.setType(node.getClass().getName());
                    ruleNode.setConfigurationVersion(CONFIGURATION_VERSION);
                    ruleNode.setConfiguration(JacksonUtil.valueToTree(createDefaultConfiguration(node)));
                    return ruleNode;
                })
                .toList();

        RULE_CHAIN_META_DATA.setFirstNodeIndex(0);
        RULE_CHAIN_META_DATA.setNodes(ruleNodes);
    }

    private static NodeConfiguration<?> createDefaultConfiguration(TbNode node) {
        try {
            org.thingsboard.rule.engine.api.RuleNode annotation = node.getClass().getAnnotation(org.thingsboard.rule.engine.api.RuleNode.class);
            Constructor<?> constructor = annotation.configClazz().getConstructor();
            NodeConfiguration<?> configInstance = (NodeConfiguration<?>) constructor.newInstance();

            return configInstance.defaultConfiguration();
        } catch (Exception e) {
            throw new RuntimeException("Exception during creating RuleNodeConfiguration for node - " + node, e);
        }
    }

    @ParameterizedTest(name = "Test Sanitize Metadata For Edge: {0}")
    @MethodSource("provideEdgeVersions")
    @DisplayName("Test Sanitize Metadata For Legacy Edge Version")
    public void testSanitizeMetadataForLegacyEdgeVersion(EdgeVersion edgeVersion) {
        // WHEN
        List<RuleNode> ruleNodes = sanitizeMetadataForLegacyEdgeVersion(edgeVersion);

        // THEN
        ruleNodes.forEach(ruleNode -> {
            checkUpdateNodeConfigurationsForLegacyEdge(ruleNode, edgeVersion);
            checkRemoveExcludedNodesForLegacyEdge(ruleNode, edgeVersion);
        });
    }

    @Test
    @DisplayName("Test constructEdgeConfiguration with null edgeLicenseKey and cloudEndpoint")
    public void testConstructEdgeConfigurationWithNulls() {
        Edge edge = new Edge();
        edge.setId(new EdgeId(UUID.randomUUID()));
        edge.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        edge.setName("Test Edge");
        edge.setType("Test Type");
        edge.setRoutingKey(UUID.randomUUID().toString());
        edge.setSecret(UUID.randomUUID().toString());
        edge.setEdgeLicenseKey(null);
        edge.setCloudEndpoint(null);
        edge.setAdditionalInfo(JacksonUtil.newObjectNode());

        EdgeConfiguration edgeConfiguration = EdgeMsgConstructorUtils.constructEdgeConfiguration(edge, 1);
        Assertions.assertNotNull(edgeConfiguration);
        Assertions.assertEquals(edge.getName(), edgeConfiguration.getName());
    }

    private List<RuleNode> sanitizeMetadataForLegacyEdgeVersion(EdgeVersion edgeVersion) {
        String metadataUpdateMsg = EdgeMsgConstructorUtils.constructRuleChainMetadataUpdatedMsg(
                UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE,
                RULE_CHAIN_META_DATA,
                edgeVersion
        ).getEntity();

        RuleChainMetaData updatedMetaData = JacksonUtil.fromString(metadataUpdateMsg, RuleChainMetaData.class, true);
        Assertions.assertNotNull(updatedMetaData, "RuleChainMetaData should not be null after update.");

        return updatedMetaData.getNodes();
    }

    private void checkUpdateNodeConfigurationsForLegacyEdge(RuleNode ruleNode, EdgeVersion edgeVersion) {
        if (IGNORED_PARAMS_BY_EDGE_VERSION.containsKey(edgeVersion) && IGNORED_PARAMS_BY_EDGE_VERSION.get(edgeVersion).containsKey(ruleNode.getType())) {
            String ignoredParam = IGNORED_PARAMS_BY_EDGE_VERSION.get(edgeVersion).get(ruleNode.getType());

            Assertions.assertFalse(ruleNode.getConfiguration().has(ignoredParam),
                    String.format("RuleNode '%s' for EdgeVersion '%s' should ignore '%s' config parameter.", ruleNode.getName(), edgeVersion, ignoredParam));
        }
    }

    private void checkRemoveExcludedNodesForLegacyEdge(RuleNode ruleNode, EdgeVersion edgeVersion) {
        boolean isNodeExcluded = Optional.ofNullable(EXCLUDED_NODES_BY_EDGE_VERSION.get(edgeVersion))
                .map(excludedNodes -> !excludedNodes.contains(ruleNode.getType()))
                .orElse(true);

        Assertions.assertTrue(isNodeExcluded,
                String.format("For EdgeVersion '%s', ruleNode '%s' should not be included.", edgeVersion, ruleNode.getType()));
    }

    @Test
    @DisplayName("mergeDownlinkDuplicates: latest per attribute key is retained and duplicates removed")
    public void testMergeDownlinkDuplicates() {
        UUID deviceId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());

        var deviceAttrUpdate1 = createEdgeEvent(tenantId, 1, EdgeEventActionType.ATTRIBUTES_UPDATED,
                deviceId, EdgeEventType.DEVICE, createAttrBody(1_000L, "{\"a\":1,\"b\":1,\"d\":1}"));
        var deviceAttrUpdate2 = createEdgeEvent(tenantId, 2, EdgeEventActionType.ATTRIBUTES_UPDATED,
                deviceId, EdgeEventType.DEVICE, createAttrBody(2_000L, "{\"a\":2,\"b\":2,\"c\":2}"));
        var deviceAttrUpdate3 = createEdgeEvent(tenantId, 3, EdgeEventActionType.ATTRIBUTES_UPDATED,
                deviceId, EdgeEventType.DEVICE, createAttrBody(3_000L, "{\"a\":3,\"d\":3}"));

        var deviceUpdate = createEdgeEvent(tenantId, 4, EdgeEventActionType.UPDATED,
                deviceId, EdgeEventType.DEVICE, null);
        var deviceUpdateDup = createEdgeEvent(tenantId, 5, EdgeEventActionType.UPDATED,
                deviceId, EdgeEventType.DEVICE, null);

        var assetAttrUpdate1 = createEdgeEvent(tenantId, 6, EdgeEventActionType.ATTRIBUTES_UPDATED,
                assetId, EdgeEventType.ASSET, createAttrBody(6_000L, "{\"a\":6,\"d\":6}"));
        var assetAttrUpdate2 = createEdgeEvent(tenantId, 7, EdgeEventActionType.ATTRIBUTES_UPDATED,
                assetId, EdgeEventType.ASSET, createAttrBody(7_000L, "{\"a\":7,\"b\":7,\"c\":7}"));
        var assetAttrUpdate3 = createEdgeEvent(tenantId, 8, EdgeEventActionType.ATTRIBUTES_UPDATED,
                assetId, EdgeEventType.ASSET, createAttrBody(8_000L, "{\"a\":8,\"d\":8}"));

        List<EdgeEvent> input = List.of(deviceAttrUpdate1, deviceAttrUpdate2, deviceAttrUpdate3,
                deviceUpdate, deviceUpdateDup,
                assetAttrUpdate1, assetAttrUpdate2, assetAttrUpdate3);
        List<EdgeEvent> merged = EdgeMsgConstructorUtils.mergeAndFilterDownlinkDuplicates(input);

        Assertions.assertEquals(5, merged.size());

        EdgeEvent deviceMergedAttrBC = merged.get(0);
        Assertions.assertEquals(2, deviceMergedAttrBC.getSeqId());
        Assertions.assertEquals(deviceId, deviceMergedAttrBC.getEntityId());
        Assertions.assertEquals(2_000L, deviceMergedAttrBC.getBody().get("ts").asLong());
        Assertions.assertEquals(2, getIntValue(deviceMergedAttrBC.getBody(), "b"));
        Assertions.assertEquals(2, getIntValue(deviceMergedAttrBC.getBody(), "c"));
        Assertions.assertNull(getIntValue(deviceMergedAttrBC.getBody(), "a"));

        EdgeEvent deviceMergedAttrAD = merged.get(1);
        Assertions.assertEquals(3, deviceMergedAttrAD.getSeqId());
        Assertions.assertEquals(deviceId, deviceMergedAttrAD.getEntityId());
        Assertions.assertEquals(3_000L, deviceMergedAttrAD.getBody().get("ts").asLong());
        Assertions.assertEquals(3, getIntValue(deviceMergedAttrAD.getBody(), "a"));
        Assertions.assertEquals(3, getIntValue(deviceMergedAttrAD.getBody(), "d"));

        EdgeEvent mergedDeviceUpdate = merged.get(2);
        Assertions.assertEquals(4, mergedDeviceUpdate.getSeqId());
        Assertions.assertEquals(EdgeEventActionType.UPDATED, mergedDeviceUpdate.getAction());

        EdgeEvent assetMergedAttrBC = merged.get(3);
        Assertions.assertEquals(7, assetMergedAttrBC.getSeqId());
        Assertions.assertEquals(assetId, assetMergedAttrBC.getEntityId());
        Assertions.assertEquals(7_000L, assetMergedAttrBC.getBody().get("ts").asLong());
        Assertions.assertEquals(7, getIntValue(assetMergedAttrBC.getBody(), "b"));
        Assertions.assertEquals(7, getIntValue(assetMergedAttrBC.getBody(), "c"));
        Assertions.assertNull(getIntValue(assetMergedAttrBC.getBody(), "a"));

        EdgeEvent assetMergedAttrAD = merged.get(4);
        Assertions.assertEquals(8, assetMergedAttrAD.getSeqId());
        Assertions.assertEquals(assetId, assetMergedAttrAD.getEntityId());
        Assertions.assertEquals(8_000L, assetMergedAttrAD.getBody().get("ts").asLong());
        Assertions.assertEquals(8, getIntValue(assetMergedAttrAD.getBody(), "a"));
        Assertions.assertEquals(8, getIntValue(assetMergedAttrAD.getBody(), "d"));
    }

    @Test
    public void testMergeDownlinkDuplicates_attrBodyHasNoTs_returnOriginalList() {
        UUID deviceId = UUID.randomUUID();
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());

        var deviceAttrUpdate1 = createEdgeEvent(tenantId, 1, EdgeEventActionType.ATTRIBUTES_UPDATED,
                deviceId, EdgeEventType.DEVICE, createAttrBodyWithoutTs("{\"a\":1,\"b\":1,\"d\":1}"));
        var deviceAttrUpdate2 = createEdgeEvent(tenantId, 2, EdgeEventActionType.ATTRIBUTES_UPDATED,
                deviceId, EdgeEventType.DEVICE, createAttrBodyWithoutTs("{\"a\":2,\"b\":2,\"c\":2}"));
        var deviceAttrUpdate3 = createEdgeEvent(tenantId, 3, EdgeEventActionType.ATTRIBUTES_UPDATED,
                deviceId, EdgeEventType.DEVICE, createAttrBodyWithoutTs("{\"a\":3,\"d\":3}"));

        List<EdgeEvent> input = List.of(deviceAttrUpdate1, deviceAttrUpdate2, deviceAttrUpdate3);
        List<EdgeEvent> merged = EdgeMsgConstructorUtils.mergeAndFilterDownlinkDuplicates(input);

        Assertions.assertEquals(3, merged.size());
        Assertions.assertEquals(deviceAttrUpdate1, merged.get(0));
        Assertions.assertEquals(deviceAttrUpdate2, merged.get(1));
        Assertions.assertEquals(deviceAttrUpdate3, merged.get(2));
    }

    private Integer getIntValue(JsonNode body, String key) {
        return body.get("kv").get(key) != null ? body.get("kv").get(key).asInt() : null;
    }

    private static JsonNode createAttrBodyWithoutTs(String kvJson) {
        return JacksonUtil.toJsonNode("{\"kv\":" + kvJson + "}");
    }

    private static JsonNode createAttrBody(long ts, String kvJson) {
        return JacksonUtil.toJsonNode("{\"ts\":" + ts + ",\"kv\":" + kvJson + "}");
    }

    private static EdgeEvent createEdgeEvent(TenantId tenantId,
                                             long seqId,
                                             EdgeEventActionType action,
                                             UUID entityId,
                                             EdgeEventType type,
                                             JsonNode body) {
        EdgeEvent edgeEvent = new EdgeEvent();
        edgeEvent.setSeqId(seqId);
        edgeEvent.setTenantId(tenantId);
        edgeEvent.setAction(action);
        edgeEvent.setEntityId(entityId);
        edgeEvent.setType(type);
        edgeEvent.setBody(body);
        return edgeEvent;
    }

    @Test
    public void testConstructAssetUpdatedMsg_versionIsReset() {
        Asset asset = new Asset();
        asset.setId(new AssetId(UUID.randomUUID()));
        asset.setName("Test Asset");
        asset.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructAssetUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, asset, null).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Asset version should be null in serialized message");
    }

    @Test
    public void testConstructAssetProfileUpdatedMsg_versionIsReset() {
        AssetProfile assetProfile = new AssetProfile();
        assetProfile.setId(new AssetProfileId(UUID.randomUUID()));
        assetProfile.setName("Test Asset Profile");
        assetProfile.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructAssetProfileUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, assetProfile).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "AssetProfile version should be null in serialized message");
    }

    @Test
    public void testConstructCustomerUpdatedMsg_versionIsReset() {
        Customer customer = new Customer();
        customer.setId(new CustomerId(UUID.randomUUID()));
        customer.setTitle("Test Customer");
        customer.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructCustomerUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, customer, null).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Customer version should be null in serialized message");
    }

    @Test
    public void testConstructDashboardUpdatedMsg_versionIsReset() {
        Dashboard dashboard = new Dashboard();
        dashboard.setId(new DashboardId(UUID.randomUUID()));
        dashboard.setTitle("Test Dashboard");
        dashboard.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructDashboardUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, dashboard, null).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Dashboard version should be null in serialized message");
    }

    @Test
    public void testConstructDeviceUpdatedMsg_versionIsReset() {
        Device device = new Device();
        device.setId(new DeviceId(UUID.randomUUID()));
        device.setName("Test Device");
        device.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructDeviceUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, device, null).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Device version should be null in serialized message");
    }

    @Test
    public void testConstructDeviceCredentialsUpdatedMsg_versionIsReset() {
        DeviceCredentials credentials = new DeviceCredentials();
        credentials.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructDeviceCredentialsUpdatedMsg(credentials).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "DeviceCredentials version should be null in serialized message");
    }

    @Test
    public void testConstructEntityViewUpdatedMsg_versionIsReset() {
        EntityView entityView = new EntityView();
        entityView.setId(new EntityViewId(UUID.randomUUID()));
        entityView.setName("Test EntityView");
        entityView.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructEntityViewUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, entityView, null).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "EntityView version should be null in serialized message");
    }

    @Test
    public void testConstructRelationUpdatedMsg_versionIsReset() {
        EntityRelation relation = new EntityRelation();
        relation.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructRelationUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, relation).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "EntityRelation version should be null in serialized message");
    }

    @Test
    public void testConstructRuleChainUpdatedMsg_versionIsReset() {
        RuleChain ruleChain = new RuleChain();
        ruleChain.setId(new org.thingsboard.server.common.data.id.RuleChainId(UUID.randomUUID()));
        ruleChain.setName("Test RuleChain");
        ruleChain.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructRuleChainUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, ruleChain, false).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "RuleChain version should be null in serialized message");
    }

    @Test
    public void testConstructTenantUpdateMsg_versionIsReset() {
        Tenant tenant = new Tenant();
        tenant.setId(TenantId.fromUUID(UUID.randomUUID()));
        tenant.setTitle("Test Tenant");
        tenant.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructTenantUpdateMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, tenant).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Tenant version should be null in serialized message");
    }

    @Test
    public void testConstructUserUpdatedMsg_versionIsReset() {
        User user = new User();
        user.setId(new UserId(UUID.randomUUID()));
        user.setEmail("test@test.com");
        user.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructUserUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, user, null).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "User version should be null in serialized message");
    }

    @Test
    public void testConstructRuleChainMetadataUpdatedMsg_versionIsReset() {
        RuleChainMetaData metaData = new RuleChainMetaData();
        metaData.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructRuleChainMetadataUpdatedMsg(
                UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, metaData, EdgeVersion.V_4_0_0).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "RuleChainMetaData version should be null in serialized message");
    }

    @Test
    public void testConstructConverterUpdateMsg_versionIsReset() {
        Converter converter = new Converter();
        converter.setId(new ConverterId(UUID.randomUUID()));
        converter.setName("Test Converter");
        converter.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructConverterUpdateMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, converter).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Converter version should be null in serialized message");
    }

    @Test
    public void testConstructEntityGroupUpdatedMsg_versionIsReset() {
        EntityGroup entityGroup = new EntityGroup();
        entityGroup.setId(new EntityGroupId(UUID.randomUUID()));
        entityGroup.setName("Test EntityGroup");
        entityGroup.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructEntityGroupUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, entityGroup).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "EntityGroup version should be null in serialized message");
    }

    @Test
    public void testConstructRoleProto_versionIsReset() {
        Role role = new Role();
        role.setId(new RoleId(UUID.randomUUID()));
        role.setName("Test Role");
        role.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructRoleProto(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, role, EdgeVersion.V_LATEST).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Role version should be null in serialized message");
    }

    @Test
    public void testConstructRoleProto_ruleEngineCallLeftOutForEdgeOlderThan4421() {
        Role role = roleWithPermissions(RoleType.GENERIC, "{\"DEVICE\":[\"READ\",\"WRITE\",\"RULE_ENGINE_CALL\"],\"ALL\":[\"RULE_ENGINE_CALL\"]}");
        role.setExcludedPermissions(JacksonUtil.toJsonNode("{\"ASSET\":[\"WRITE\",\"RULE_ENGINE_CALL\"]}"));

        JsonNode json = JacksonUtil.toJsonNode(EdgeMsgConstructorUtils.constructRoleProto(
                UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, role, EdgeVersion.V_4_4_2).getEntity());

        Assertions.assertEquals(JacksonUtil.toJsonNode("{\"DEVICE\":[\"READ\",\"WRITE\"],\"ALL\":[]}"), json.get("permissions"));
        Assertions.assertEquals(JacksonUtil.toJsonNode("{\"ASSET\":[\"WRITE\"]}"), json.get("excludedPermissions"));
        Assertions.assertEquals(role.getName(), json.get("name").asText());
        Assertions.assertEquals(RoleType.GENERIC.name(), json.get("type").asText());
        Assertions.assertTrue(role.getPermissions().toString().contains("RULE_ENGINE_CALL"), "the role itself must not be modified");
    }

    @Test
    public void testConstructRoleProto_groupRoleRuleEngineCallLeftOutForOlderEdge() {
        Role role = roleWithPermissions(RoleType.GROUP, "[\"READ\",\"RULE_ENGINE_CALL\"]");

        JsonNode json = JacksonUtil.toJsonNode(EdgeMsgConstructorUtils.constructRoleProto(
                UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, role, EdgeVersion.V_4_3_1_9).getEntity());

        Assertions.assertEquals(JacksonUtil.toJsonNode("[\"READ\"]"), json.get("permissions"));
    }

    @Test
    public void testConstructRoleProto_ruleEngineCallKeptForEdge4421AndNewer() {
        Role role = roleWithPermissions(RoleType.GROUP, "[\"READ\",\"RULE_ENGINE_CALL\"]");

        for (EdgeVersion edgeVersion : List.of(EdgeVersion.V_4_4_2_1, EdgeVersion.V_LATEST)) {
            JsonNode json = JacksonUtil.toJsonNode(EdgeMsgConstructorUtils.constructRoleProto(
                    UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, role, edgeVersion).getEntity());
            Assertions.assertEquals(JacksonUtil.toJsonNode("[\"READ\",\"RULE_ENGINE_CALL\"]"), json.get("permissions"));
        }
    }

    @Test
    public void testConstructRoleProto_readByOriginatorLeftOutForEdgeOlderThan4421() {
        Role role = roleWithPermissions(RoleType.GENERIC, "{\"ALARM\":[\"READ_BY_ORIGINATOR\",\"WRITE\"]}");
        role.setExcludedPermissions(JacksonUtil.toJsonNode("{\"ALL\":[\"READ\",\"READ_BY_ORIGINATOR\"]}"));

        JsonNode olderEdge = JacksonUtil.toJsonNode(EdgeMsgConstructorUtils.constructRoleProto(
                UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, role, EdgeVersion.V_4_4_2).getEntity());
        Assertions.assertEquals(JacksonUtil.toJsonNode("{\"ALARM\":[\"WRITE\"]}"), olderEdge.get("permissions"));
        Assertions.assertEquals(JacksonUtil.toJsonNode("{\"ALL\":[\"READ\"]}"), olderEdge.get("excludedPermissions"));

        JsonNode newerEdge = JacksonUtil.toJsonNode(EdgeMsgConstructorUtils.constructRoleProto(
                UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, role, EdgeVersion.V_4_4_2_1).getEntity());
        Assertions.assertEquals(role.getPermissions(), newerEdge.get("permissions"));
        Assertions.assertEquals(role.getExcludedPermissions(), newerEdge.get("excludedPermissions"));
    }

    private static Role roleWithPermissions(RoleType type, String permissions) {
        Role role = new Role();
        role.setId(new RoleId(UUID.randomUUID()));
        role.setName("Rule engine callers");
        role.setType(type);
        role.setPermissions(JacksonUtil.toJsonNode(permissions));
        return role;
    }

    @Test
    public void testConstructIntegrationUpdateMsg_versionIsReset() {
        Integration integration = new Integration();
        integration.setId(new IntegrationId(UUID.randomUUID()));
        integration.setName("Test Integration");
        integration.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructIntegrationUpdateMsg(
                UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, integration, JacksonUtil.newObjectNode()).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "Integration version should be null in serialized message");
    }

    @Test
    public void testConstructSchedulerEventUpdatedMsg_versionIsReset() {
        SchedulerEvent schedulerEvent = new SchedulerEvent();
        schedulerEvent.setId(new SchedulerEventId(UUID.randomUUID()));
        schedulerEvent.setName("Test SchedulerEvent");
        schedulerEvent.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructSchedulerEventUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, schedulerEvent).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "SchedulerEvent version should be null in serialized message");
    }

    @Test
    public void testConstructReportTemplateUpdatedMsg_versionIsReset() {
        ReportTemplate reportTemplate = new ReportTemplate();
        reportTemplate.setId(new ReportTemplateId(UUID.randomUUID()));
        reportTemplate.setName("Test ReportTemplate");
        reportTemplate.setVersion(42L);

        String entity = EdgeMsgConstructorUtils.constructReportTemplateUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, reportTemplate).getEntity();
        JsonNode json = JacksonUtil.toJsonNode(entity);

        Assertions.assertTrue(json.get("version") == null || json.get("version").isNull(),
                "ReportTemplate version should be null in serialized message");
    }

    @Test
    public void testUserCredentialsUpdatedMsgWithoutTokens() {
        UserCredentials userCredentials = new UserCredentials();
        userCredentials.setUserId(new UserId(UUID.randomUUID()));
        userCredentials.setEnabled(true);
        userCredentials.setPassword("$2a$10$passwordHash");
        userCredentials.setActivateToken("activateToken");
        userCredentials.setActivateTokenExpTime(System.currentTimeMillis());
        userCredentials.setResetToken("resetToken");
        userCredentials.setResetTokenExpTime(System.currentTimeMillis());

        UserCredentialsUpdateMsg userCredentialsUpdateMsg = EdgeMsgConstructorUtils.constructUserCredentialsUpdatedMsg(userCredentials);
        UserCredentials sentUserCredentials = JacksonUtil.fromString(userCredentialsUpdateMsg.getEntity(), UserCredentials.class, true);

        Assertions.assertNotNull(sentUserCredentials);
        Assertions.assertEquals(userCredentials.getUserId(), sentUserCredentials.getUserId());
        Assertions.assertEquals(userCredentials.getPassword(), sentUserCredentials.getPassword());
        Assertions.assertTrue(sentUserCredentials.isEnabled());
        Assertions.assertNull(sentUserCredentials.getActivateToken());
        Assertions.assertNull(sentUserCredentials.getActivateTokenExpTime());
        Assertions.assertNull(sentUserCredentials.getResetToken());
        Assertions.assertNull(sentUserCredentials.getResetTokenExpTime());
        Assertions.assertEquals("resetToken", userCredentials.getResetToken());
    }

}
