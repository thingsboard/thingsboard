// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.edge;

import com.datastax.oss.driver.api.core.uuid.Uuids;
import com.fasterxml.jackson.core.type.TypeReference;
import org.awaitility.Awaitility;
import org.junit.Assert;
import org.junit.Test;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.metadata.TbGetAttributesNodeConfiguration;
import org.thingsboard.rule.engine.util.TbMsgSource;
import org.thingsboard.server.common.data.edge.Edge;
import org.thingsboard.server.common.data.edge.EdgeProfile;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainMetaData;
import org.thingsboard.server.common.data.rule.RuleChainType;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.gen.edge.v1.EdgeVersion;
import org.thingsboard.server.gen.edge.v1.RuleChainMetadataRequestMsg;
import org.thingsboard.server.gen.edge.v1.RuleChainMetadataUpdateMsg;
import org.thingsboard.server.gen.edge.v1.RuleChainUpdateMsg;
import org.thingsboard.server.gen.edge.v1.UpdateMsgType;
import org.thingsboard.server.gen.edge.v1.UplinkMsg;
import org.thingsboard.server.gen.edge.v1.UplinkResponseMsg;
import org.thingsboard.server.service.edge.EdgeMsgConstructorUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
public class RuleChainEdgeTest extends AbstractEdgeTest {

    private static final int CONFIGURATION_VERSION = 5;

    @Test
    public void testRuleChains() throws Exception {
        // create rule chain: 2 messages from create rule chain, 2 messages from load metadata
        edgeImitator.expectMessageAmount(4);
        RuleChain ruleChain = new RuleChain();
        ruleChain.setName("Edge Test Rule Chain");
        ruleChain.setType(RuleChainType.EDGE);
        RuleChain savedRuleChain = doPost("/api/ruleChain", ruleChain, RuleChain.class);
        doPost("/api/edge/" + edge.getUuidId()
                + "/ruleChain/" + savedRuleChain.getUuidId(), RuleChain.class);
        createRuleChainMetadata(savedRuleChain);
        Assert.assertTrue(edgeImitator.waitForMessages());
        List<RuleChainUpdateMsg> ruleChainUpdateMsgs = edgeImitator.findAllMessagesByType(RuleChainUpdateMsg.class);
        Assert.assertEquals(2, ruleChainUpdateMsgs.size());
        List<RuleChainMetadataUpdateMsg> ruleChainMetadataUpdateMsgs = edgeImitator.findAllMessagesByType(RuleChainMetadataUpdateMsg.class);
        Assert.assertEquals(2, ruleChainMetadataUpdateMsgs.size());
        RuleChainUpdateMsg ruleChainUpdateMsg = ruleChainUpdateMsgs.get(0);
        RuleChain ruleChainMsg = JacksonUtil.fromString(ruleChainUpdateMsg.getEntity(), RuleChain.class, true);
        Assert.assertNotNull(ruleChainMsg);
        Assert.assertTrue(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE.equals(ruleChainUpdateMsg.getMsgType()) ||
                UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE.equals(ruleChainUpdateMsg.getMsgType()));
        Assert.assertEquals(savedRuleChain.getId(), ruleChainMsg.getId());
        Assert.assertEquals(savedRuleChain.getName(), ruleChainMsg.getName());
        RuleChainMetadataUpdateMsg ruleChainMetadataUpdateMsg = ruleChainMetadataUpdateMsgs.get(0);
        RuleChainMetaData ruleChainMetaData = JacksonUtil.fromString(ruleChainMetadataUpdateMsg.getEntity(), RuleChainMetaData.class, true);
        Assert.assertNotNull(ruleChainMetaData);
        Assert.assertEquals(ruleChainMetaData.getRuleChainId(), savedRuleChain.getId());
        for (RuleNode ruleNode : ruleChainMetaData.getNodes()) {
            Assert.assertEquals(CONFIGURATION_VERSION, ruleNode.getConfigurationVersion());
        }

        // unassign rule chain from edge
        edgeImitator.expectMessageAmount(1);
        doDelete("/api/edge/" + edge.getUuidId()
                + "/ruleChain/" + savedRuleChain.getUuidId(), RuleChain.class);
        Assert.assertTrue(edgeImitator.waitForMessages());
        Optional<RuleChainUpdateMsg> ruleChainUpdateMsgOpt = edgeImitator.findMessageByType(RuleChainUpdateMsg.class);
        Assert.assertTrue(ruleChainUpdateMsgOpt.isPresent());
        ruleChainUpdateMsg = ruleChainUpdateMsgOpt.get();
        Assert.assertEquals(UpdateMsgType.ENTITY_DELETED_RPC_MESSAGE, ruleChainUpdateMsg.getMsgType());
        Assert.assertEquals(ruleChainUpdateMsg.getIdMSB(), savedRuleChain.getUuidId().getMostSignificantBits());
        Assert.assertEquals(ruleChainUpdateMsg.getIdLSB(), savedRuleChain.getUuidId().getLeastSignificantBits());

        // delete rule chain
        edgeImitator.expectMessageAmount(1);
        doDelete("/api/ruleChain/" + savedRuleChain.getUuidId())
                .andExpect(status().isOk());
        Assert.assertTrue(edgeImitator.waitForMessages(5));
    }

    @Test
    public void testRuleChainToCloud() throws Exception {
        String ruleChainName = "Rule Chain Edge";
        UUID uuid = Uuids.timeBased();

        // create rule chain on edge
        RuleChain edgeRuleChain = new RuleChain();
        edgeRuleChain.setTenantId(tenantId);
        edgeRuleChain.setId(new RuleChainId(uuid));
        edgeRuleChain.setName(ruleChainName);
        UplinkMsg.Builder uplinkMsgBuilder = UplinkMsg.newBuilder();
        RuleChainUpdateMsg.Builder ruleChainUpdateMsgBuilder = RuleChainUpdateMsg.newBuilder();
        ruleChainUpdateMsgBuilder.setIdMSB(uuid.getMostSignificantBits());
        ruleChainUpdateMsgBuilder.setIdLSB(uuid.getLeastSignificantBits());
        ruleChainUpdateMsgBuilder.setEntity(JacksonUtil.toString(edgeRuleChain));
        ruleChainUpdateMsgBuilder.setMsgType(UpdateMsgType.ENTITY_CREATED_RPC_MESSAGE);
        testAutoGeneratedCodeByProtobuf(ruleChainUpdateMsgBuilder);
        uplinkMsgBuilder.addRuleChainUpdateMsg(ruleChainUpdateMsgBuilder.build());

        testAutoGeneratedCodeByProtobuf(uplinkMsgBuilder);

        edgeImitator.expectResponsesAmount(1);
        edgeImitator.sendUplinkMsg(uplinkMsgBuilder.build());

        Assert.assertTrue(edgeImitator.waitForResponses());

        UplinkResponseMsg latestResponseMsg = edgeImitator.getLatestResponseMsg();
        Assert.assertTrue(latestResponseMsg.getSuccess());

        RuleChain ruleChain = doGet("/api/ruleChain/" + uuid, RuleChain.class);
        Assert.assertNotNull(ruleChain);
        Assert.assertEquals("Rule Chain Edge", ruleChain.getName());

        // update rule chain on edge
        edgeRuleChain.setName(ruleChainName + " Updated");
        uplinkMsgBuilder = UplinkMsg.newBuilder();
        ruleChainUpdateMsgBuilder = RuleChainUpdateMsg.newBuilder();
        ruleChainUpdateMsgBuilder.setIdMSB(uuid.getMostSignificantBits());
        ruleChainUpdateMsgBuilder.setIdLSB(uuid.getLeastSignificantBits());
        ruleChainUpdateMsgBuilder.setEntity(JacksonUtil.toString(edgeRuleChain));
        ruleChainUpdateMsgBuilder.setMsgType(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE);
        testAutoGeneratedCodeByProtobuf(ruleChainUpdateMsgBuilder);
        uplinkMsgBuilder.addRuleChainUpdateMsg(ruleChainUpdateMsgBuilder.build());

        testAutoGeneratedCodeByProtobuf(uplinkMsgBuilder);

        edgeImitator.expectResponsesAmount(1);
        edgeImitator.sendUplinkMsg(uplinkMsgBuilder.build());

        Assert.assertTrue(edgeImitator.waitForResponses());

        latestResponseMsg = edgeImitator.getLatestResponseMsg();
        Assert.assertTrue(latestResponseMsg.getSuccess());

        ruleChain = doGet("/api/ruleChain/" + uuid, RuleChain.class);
        Assert.assertNotNull(ruleChain);
        Assert.assertEquals(ruleChainName + " Updated", ruleChain.getName());
    }

    private RuleChainMetaData createRuleChainMetadata(RuleChain ruleChain) {
        RuleChainMetaData ruleChainMetaData = new RuleChainMetaData();
        ruleChainMetaData.setRuleChainId(ruleChain.getId());

        RuleNode ruleNode1 = new RuleNode();
        ruleNode1.setName("name1");
        ruleNode1.setType(org.thingsboard.rule.engine.metadata.TbGetAttributesNode.class.getName());
        ruleNode1.setConfigurationVersion(CONFIGURATION_VERSION);
        TbGetAttributesNodeConfiguration configuration = new TbGetAttributesNodeConfiguration();
        configuration.setFetchTo(TbMsgSource.METADATA);
        configuration.setServerAttributeNames(Collections.singletonList("serverAttributeKey2"));
        ruleNode1.setConfiguration(JacksonUtil.valueToTree(configuration));

        RuleNode ruleNode2 = new RuleNode();
        ruleNode2.setName("name2");
        ruleNode2.setType(org.thingsboard.rule.engine.metadata.TbGetAttributesNode.class.getName());
        ruleNode2.setConfigurationVersion(CONFIGURATION_VERSION);
        ruleNode2.setConfiguration(JacksonUtil.valueToTree(configuration));

        RuleNode ruleNode3 = new RuleNode();
        ruleNode3.setName("name3");
        ruleNode3.setType(org.thingsboard.rule.engine.metadata.TbGetAttributesNode.class.getName());
        ruleNode3.setConfigurationVersion(CONFIGURATION_VERSION);
        ruleNode3.setConfiguration(JacksonUtil.valueToTree(configuration));

        List<RuleNode> ruleNodes = new ArrayList<>();
        ruleNodes.add(ruleNode1);
        ruleNodes.add(ruleNode2);
        ruleNodes.add(ruleNode3);
        ruleChainMetaData.setFirstNodeIndex(0);
        ruleChainMetaData.setNodes(ruleNodes);

        ruleChainMetaData.addConnectionInfo(0, 1, "success");
        ruleChainMetaData.addConnectionInfo(0, 2, "fail");
        ruleChainMetaData.addConnectionInfo(1, 2, "success");

        return doPost("/api/ruleChain/metadata", ruleChainMetaData, RuleChainMetaData.class);
    }

    @Test
    public void testUpdateRootRuleChain() throws Exception {
        edgeImitator.expectMessageAmount(2);
        updateRootRuleChainMetadata();
        Assert.assertTrue(edgeImitator.waitForMessages());

        Optional<RuleChainUpdateMsg> ruleChainUpdateMsgOpt = edgeImitator.findMessageByType(RuleChainUpdateMsg.class);
        Assert.assertTrue(ruleChainUpdateMsgOpt.isPresent());
        Optional<RuleChainMetadataUpdateMsg> ruleChainMetadataUpdateMsgOpt = edgeImitator.findMessageByType(RuleChainMetadataUpdateMsg.class);
        Assert.assertTrue(ruleChainMetadataUpdateMsgOpt.isPresent());
    }

    @Test
    public void testSetRootRuleChainViaProfile() throws Exception {
        EdgeProfile profile = doGet("/api/edgeProfile/" + edge.getEdgeProfileId().getId(), EdgeProfile.class);
        RuleChainId originalRoot = profile.getRootRuleChainId();

        RuleChain ruleChain = new RuleChain();
        ruleChain.setName("Edge New Root Rule Chain");
        ruleChain.setType(RuleChainType.EDGE);
        RuleChain savedRuleChain = doPost("/api/ruleChain", ruleChain, RuleChain.class);

        // add to profile -> assigned to the edge asynchronously (rule chain + metadata); settle it first, because the
        // metadata save below only reaches the edge through the EDGE->RULE_CHAIN relation the assignment creates
        edgeImitator.expectMessageAmount(2);
        doPost("/api/edgeProfile/" + profile.getUuidId() + "/ruleChain/" + savedRuleChain.getUuidId(), EdgeProfile.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        // metadata update -> rule chain + metadata
        edgeImitator.expectMessageAmount(2);
        RuleChainMetaData metaData = createRuleChainMetadata(savedRuleChain);
        Assert.assertTrue(edgeImitator.waitForMessages());

        // set new root on the profile -> edge receives the chain flagged root
        edgeImitator.expectMessageAmount(2);
        doPost("/api/edgeProfile/" + profile.getUuidId() + "/ruleChain/" + savedRuleChain.getUuidId() + "/root", "", EdgeProfile.class);
        Assert.assertTrue(edgeImitator.waitForMessages());
        Optional<RuleChainUpdateMsg> ruleChainUpdateMsgOpt = edgeImitator.findMessageByType(RuleChainUpdateMsg.class);
        Assert.assertTrue(ruleChainUpdateMsgOpt.isPresent());
        RuleChain ruleChainMsg = JacksonUtil.fromString(ruleChainUpdateMsgOpt.get().getEntity(), RuleChain.class, true);
        Assert.assertNotNull(ruleChainMsg);
        Assert.assertTrue(ruleChainMsg.isRoot());
        Assert.assertEquals(savedRuleChain.getId(), ruleChainMsg.getId());
        Awaitility.await().atMost(10, TimeUnit.SECONDS).until(() ->
                savedRuleChain.getId().equals(doGet("/api/edge/" + edge.getUuidId(), Edge.class).getRootRuleChainId()));

        // metadata update of the current root -> edge still receives the chain flagged root
        edgeImitator.expectMessageAmount(2);
        createRuleChainMetadata(savedRuleChain);
        Assert.assertTrue(edgeImitator.waitForMessages());
        ruleChainUpdateMsgOpt = edgeImitator.findMessageByType(RuleChainUpdateMsg.class);
        Assert.assertTrue(ruleChainUpdateMsgOpt.isPresent());
        ruleChainMsg = JacksonUtil.fromString(ruleChainUpdateMsgOpt.get().getEntity(), RuleChain.class, true);
        Assert.assertNotNull(ruleChainMsg);
        Assert.assertTrue(ruleChainMsg.isRoot());

        // revert root on the profile
        edgeImitator.expectMessageAmount(1);
        doPost("/api/edgeProfile/" + profile.getUuidId() + "/ruleChain/" + originalRoot.getId() + "/root", "", EdgeProfile.class);
        Assert.assertTrue(edgeImitator.waitForMessages());

        // remove from profile -> stamped relation unassigned
        edgeImitator.expectMessageAmount(1);
        doDelete("/api/edgeProfile/" + profile.getUuidId() + "/ruleChain/" + savedRuleChain.getUuidId()).andExpect(status().isOk());
        Assert.assertTrue(edgeImitator.waitForMessages());

        edgeImitator.expectMessageAmount(1);
        doDelete("/api/ruleChain/" + savedRuleChain.getUuidId()).andExpect(status().isOk());
        Assert.assertTrue(edgeImitator.waitForMessages(5));
    }

    @Test
    public void testSendRuleChainMetadataRequestForRuleChainOfDifferentTenantToCloud() throws Exception {
        RuleChainId ruleChainId = getDifferentTenantRootRuleChainId();
        sendUplinkMsgAndVerifyNoDownlink(uplinkMsgBuilder -> uplinkMsgBuilder.addRuleChainMetadataRequestMsg(RuleChainMetadataRequestMsg.newBuilder()
                .setRuleChainIdMSB(ruleChainId.getId().getMostSignificantBits())
                .setRuleChainIdLSB(ruleChainId.getId().getLeastSignificantBits()).build()));
    }

    @Test
    public void testSendRuleChainMetadataForRuleChainOfDifferentTenantToCloud() throws Exception {
        RuleChainId ruleChainId = getDifferentTenantRootRuleChainId();
        loginDifferentTenant();
        RuleChainMetaData metaData = doGet("/api/ruleChain/" + ruleChainId.getId() + "/metadata", RuleChainMetaData.class);
        int nodesCount = metaData.getNodes().size();
        loginTenantAdmin();

        metaData.setNodes(List.of(metaData.getNodes().get(0)));
        metaData.setConnections(null);
        metaData.setFirstNodeIndex(0);
        sendUplinkMsgAndWaitForResponse(uplinkMsgBuilder -> uplinkMsgBuilder.addRuleChainMetadataUpdateMsg(
                EdgeMsgConstructorUtils.constructRuleChainMetadataUpdatedMsg(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE, metaData, EdgeVersion.V_LATEST)));

        loginDifferentTenant();
        RuleChainMetaData metaDataAfter = doGet("/api/ruleChain/" + ruleChainId.getId() + "/metadata", RuleChainMetaData.class);
        Assert.assertEquals(nodesCount, metaDataAfter.getNodes().size());
    }

    @Test
    public void testSendRuleChainWithIdOfDifferentTenantToCloud() throws Exception {
        RuleChainId ruleChainId = getDifferentTenantRootRuleChainId();
        loginDifferentTenant();
        String ruleChainName = doGet("/api/ruleChain/" + ruleChainId.getId(), RuleChain.class).getName();
        loginTenantAdmin();

        RuleChain edgeRuleChain = new RuleChain();
        edgeRuleChain.setTenantId(tenantId);
        edgeRuleChain.setId(ruleChainId);
        edgeRuleChain.setName("Changed Rule Chain");
        sendUplinkMsgAndWaitForResponse(uplinkMsgBuilder -> uplinkMsgBuilder.addRuleChainUpdateMsg(RuleChainUpdateMsg.newBuilder()
                .setMsgType(UpdateMsgType.ENTITY_UPDATED_RPC_MESSAGE)
                .setIdMSB(ruleChainId.getId().getMostSignificantBits())
                .setIdLSB(ruleChainId.getId().getLeastSignificantBits())
                .setEntity(JacksonUtil.toString(edgeRuleChain))
                .build()));

        loginDifferentTenant();
        Assert.assertEquals(ruleChainName, doGet("/api/ruleChain/" + ruleChainId.getId(), RuleChain.class).getName());
        loginTenantAdmin();
    }

    private RuleChainId getDifferentTenantRootRuleChainId() throws Exception {
        loginDifferentTenant();
        RuleChain rootRuleChain = doGetTypedWithPageLink("/api/ruleChains?type={type}&", new TypeReference<PageData<RuleChain>>() {},
                new PageLink(100), RuleChainType.CORE.name()).getData().stream().filter(RuleChain::isRoot).findFirst().orElseThrow();
        loginTenantAdmin();
        return rootRuleChain.getId();
    }

}
