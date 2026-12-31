// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.ConfigDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.HasName;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.audit.AuditLog;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.IntegrationId;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.integration.Integration;
import org.thingsboard.server.common.data.integration.IntegrationType;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainMetaData;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.dao.audit.sink.AuditLogSink;
import org.thingsboard.server.dao.entity.EntityService;
import org.thingsboard.server.dao.service.validator.AuditLogDataValidator;
import org.thingsboard.server.dao.sql.JpaExecutorService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.thingsboard.server.dao.audit.AuditLogCredentialsMasker.MASK;

@ExtendWith(MockitoExtension.class)
public class AuditLogCredentialsMaskerTest {

    private static final TenantId TENANT_ID = TenantId.fromUUID(UUID.randomUUID());
    private static final String JAAS = "org.apache.kafka.common.security.scram.ScramLoginModule required username=\"user\" password=\"pass\";";
    private static final String PLACEHOLDER = "${secret:kafka-jaas;type:TEXT}";

    @InjectMocks
    private AuditLogServiceImpl auditLogService;
    @Mock
    private EntityService entityService;
    @Mock
    private AuditLogLevelFilter auditLogLevelFilter;
    @Mock
    private AuditLogDataValidator auditLogDataValidator;
    @Mock
    private JpaExecutorService executor;
    @Mock
    private AuditLogDao auditLogDao;
    @Mock
    private AuditLogSink auditLogSink;

    @Test
    public void givenKafkaClientsConfigDef_whenCollectPasswordKeys_thenMatchKafkaPasswordProperties() {
        var passwordKeys = Stream.of(ProducerConfig.configDef(), ConsumerConfig.configDef())
                .flatMap(configDef -> configDef.configKeys().values().stream())
                .filter(key -> key.type == ConfigDef.Type.PASSWORD)
                .map(key -> key.name)
                .collect(Collectors.toSet());
        assertThat(AuditLogCredentialsMasker.KAFKA_PASSWORD_PROPERTIES).containsExactlyInAnyOrderElementsOf(passwordKeys);
    }

    @Test
    public void givenKafkaNodeWithPlainCredentials_whenLogRuleChainUpdate_thenCredentialsMasked() throws Exception {
        RuleChain ruleChain = new RuleChain(new RuleChainId(UUID.randomUUID()));
        ruleChain.setName("Kafka chain");
        RuleChainMetaData metaData = new RuleChainMetaData();
        metaData.setRuleChainId(ruleChain.getId());
        metaData.setNodes(List.of(
                ruleNode(AuditLogCredentialsMasker.KAFKA_NODE_TYPE, Map.of(
                        "sasl.jaas.config", JAAS,
                        "ssl.truststore.password", PLACEHOLDER,
                        "security.protocol", "SASL_SSL")),
                ruleNode("org.thingsboard.rule.engine.rest.TbRestApiCallNode", Map.of("sasl.jaas.config", JAAS))
        ));

        JsonNode actionData = logAndCaptureActionData(ruleChain.getId(), ruleChain, ActionType.UPDATED, null, metaData);

        JsonNode kafkaProps = actionData.get("metadata").get("nodes").get(0).get("configuration").get("otherProperties");
        assertThat(kafkaProps.get("sasl.jaas.config").asText()).isEqualTo(MASK);
        assertThat(kafkaProps.get("ssl.truststore.password").asText()).isEqualTo(PLACEHOLDER);
        assertThat(kafkaProps.get("security.protocol").asText()).isEqualTo("SASL_SSL");
        JsonNode otherNodeProps = actionData.get("metadata").get("nodes").get(1).get("configuration").get("otherProperties");
        assertThat(otherNodeProps.get("sasl.jaas.config").asText()).isEqualTo(JAAS);
        assertThat(metaData.getNodes().get(0).getConfiguration().get("otherProperties").get("sasl.jaas.config").asText()).isEqualTo(JAAS);
    }

    @Test
    public void givenKafkaIntegrationWithPlainCredentials_whenLogIntegrationUpdate_thenCredentialsMasked() throws Exception {
        Integration integration = integration(IntegrationType.KAFKA);

        JsonNode actionData = logAndCaptureActionData(integration.getId(), integration, ActionType.UPDATED, null);

        JsonNode props = actionData.get("entity").get("configuration").get("clientConfiguration").get("otherProperties");
        assertThat(props.get("sasl.jaas.config").asText()).isEqualTo(MASK);
        assertThat(props.get("ssl.key.password").asText()).isEqualTo(MASK);
        assertThat(props.get("sasl.mechanism").asText()).isEqualTo("PLAIN");
        assertThat(integration.getConfiguration().get("clientConfiguration").get("otherProperties").get("sasl.jaas.config").asText()).isEqualTo(JAAS);
    }

    @Test
    public void givenNonKafkaIntegration_whenLogIntegrationUpdate_thenConfigurationUnchanged() throws Exception {
        Integration integration = integration(IntegrationType.MQTT);

        JsonNode actionData = logAndCaptureActionData(integration.getId(), integration, ActionType.UPDATED, null);

        JsonNode props = actionData.get("entity").get("configuration").get("clientConfiguration").get("otherProperties");
        assertThat(props.get("sasl.jaas.config").asText()).isEqualTo(JAAS);
    }

    @Test
    public void givenFailedRuleChainMetaDataSave_whenLogEntityAction_thenCredentialsMasked() throws Exception {
        RuleChainMetaData metaData = new RuleChainMetaData();
        metaData.setNodes(List.of(ruleNode(AuditLogCredentialsMasker.KAFKA_NODE_TYPE, Map.of("sasl.jaas.config", JAAS))));

        JsonNode actionData = logAndCaptureActionData(new RuleChainId(EntityId.NULL_UUID), null, ActionType.ADDED, new RuntimeException("Failed to save"), metaData);

        JsonNode kafkaProps = actionData.get("metadata").get("nodes").get(0).get("configuration").get("otherProperties");
        assertThat(kafkaProps.get("sasl.jaas.config").asText()).isEqualTo(MASK);
    }

    @Test
    public void givenKafkaIntegration_whenLogIntegrationAdded_thenCredentialsMasked() throws Exception {
        Integration integration = integration(IntegrationType.KAFKA);

        JsonNode actionData = logAndCaptureActionData(integration.getId(), integration, ActionType.ADDED, null);

        JsonNode props = actionData.get("entity").get("configuration").get("clientConfiguration").get("otherProperties");
        assertThat(props.get("sasl.jaas.config").asText()).isEqualTo(MASK);
        assertThat(props.get("ssl.key.password").asText()).isEqualTo(MASK);
    }

    @ParameterizedTest
    @MethodSource("kafkaPasswordProperties")
    public void givenPlainPasswordProperty_whenMaskRuleChainMetaData_thenMasked(String key) {
        ObjectNode metaData = kafkaNodeMetaData(Map.of(key, "plain-value"));

        AuditLogCredentialsMasker.maskRuleChainMetaData(metaData);

        assertThat(kafkaProperties(metaData).get(key).asText()).isEqualTo(MASK);
    }

    @Test
    public void givenPlaceholderEmbeddedInJaasConfig_whenMaskRuleChainMetaData_thenWholeValueMasked() {
        String jaas = "org.apache.kafka.common.security.plain.PlainLoginModule required username=\"user\" password=\"" + PLACEHOLDER + "\";";
        ObjectNode metaData = kafkaNodeMetaData(Map.of("sasl.jaas.config", jaas));

        AuditLogCredentialsMasker.maskRuleChainMetaData(metaData);

        assertThat(kafkaProperties(metaData).get("sasl.jaas.config").asText()).isEqualTo(MASK);
    }

    @Test
    public void givenNullAndEmptyValues_whenMaskRuleChainMetaData_thenNullKeptAndEmptyMasked() {
        Map<String, String> otherProperties = new HashMap<>();
        otherProperties.put("sasl.jaas.config", null);
        otherProperties.put("ssl.key.password", "");
        ObjectNode metaData = kafkaNodeMetaData(otherProperties);

        AuditLogCredentialsMasker.maskRuleChainMetaData(metaData);

        assertThat(kafkaProperties(metaData).get("sasl.jaas.config").isNull()).isTrue();
        assertThat(kafkaProperties(metaData).get("ssl.key.password").asText()).isEqualTo(MASK);
    }

    @Test
    public void givenMissingOrNonObjectOtherProperties_whenMaskRuleChainMetaData_thenMetaDataUnchanged() {
        ObjectNode metaData = JacksonUtil.newObjectNode();
        ArrayNode nodes = metaData.putArray("nodes");
        nodes.addObject().put("type", AuditLogCredentialsMasker.KAFKA_NODE_TYPE).putObject("configuration").put("topicPattern", "my-topic");
        nodes.addObject().put("type", AuditLogCredentialsMasker.KAFKA_NODE_TYPE).putObject("configuration").put("otherProperties", "sasl.jaas.config=" + JAAS);
        nodes.addObject().put("type", AuditLogCredentialsMasker.KAFKA_NODE_TYPE).putNull("configuration");
        JsonNode expected = metaData.deepCopy();

        AuditLogCredentialsMasker.maskRuleChainMetaData(metaData);

        assertThat(metaData).isEqualTo(expected);
    }

    private JsonNode logAndCaptureActionData(EntityId entityId, HasName entity, ActionType actionType, Exception e, Object... additionalInfo) throws Exception {
        given(auditLogLevelFilter.logEnabled(any(), any())).willReturn(true);
        auditLogService.logEntityAction(TENANT_ID, new CustomerId(CustomerId.NULL_UUID), new UserId(UUID.randomUUID()), "user",
                entityId, entity, actionType, e, additionalInfo);
        ArgumentCaptor<Callable> submitTask = ArgumentCaptor.forClass(Callable.class);
        then(executor).should().submit(submitTask.capture());
        submitTask.getValue().call();
        ArgumentCaptor<AuditLog> auditLog = ArgumentCaptor.forClass(AuditLog.class);
        then(auditLogDao).should().save(eq(TENANT_ID), auditLog.capture());
        return auditLog.getValue().getActionData();
    }

    private static RuleNode ruleNode(String type, Map<String, String> otherProperties) {
        RuleNode node = new RuleNode();
        node.setName(type);
        node.setType(type);
        node.setConfiguration(JacksonUtil.newObjectNode().set("otherProperties", JacksonUtil.valueToTree(otherProperties)));
        return node;
    }

    private static Stream<String> kafkaPasswordProperties() {
        return AuditLogCredentialsMasker.KAFKA_PASSWORD_PROPERTIES.stream();
    }

    private static ObjectNode kafkaNodeMetaData(Map<String, String> otherProperties) {
        RuleChainMetaData metaData = new RuleChainMetaData();
        metaData.setNodes(List.of(ruleNode(AuditLogCredentialsMasker.KAFKA_NODE_TYPE, otherProperties)));
        return (ObjectNode) JacksonUtil.valueToTree(metaData);
    }

    private static JsonNode kafkaProperties(ObjectNode metaData) {
        return metaData.get("nodes").get(0).get("configuration").get("otherProperties");
    }

    private static Integration integration(IntegrationType type) {
        Integration integration = new Integration(new IntegrationId(UUID.randomUUID()));
        integration.setName("Integration");
        integration.setType(type);
        var otherProperties = JacksonUtil.valueToTree(Map.of(
                "sasl.jaas.config", JAAS,
                "ssl.key.password", "key-pass",
                "sasl.mechanism", "PLAIN"));
        var clientConfiguration = JacksonUtil.newObjectNode().set("otherProperties", otherProperties);
        integration.setConfiguration(JacksonUtil.newObjectNode().set("clientConfiguration", clientConfiguration));
        return integration;
    }

}
