// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.thingsboard.server.common.data.integration.IntegrationType;

import java.util.Set;
import java.util.regex.Pattern;

final class AuditLogCredentialsMasker {

    static final String MASK = "******";
    static final String KAFKA_NODE_TYPE = "org.thingsboard.rule.engine.kafka.TbKafkaNode";
    // ConfigDef.Type.PASSWORD keys of the kafka-clients producer and consumer, checked by AuditLogCredentialsMaskerTest
    static final Set<String> KAFKA_PASSWORD_PROPERTIES = Set.of(
            "sasl.jaas.config",
            "ssl.key.password",
            "ssl.keystore.certificate.chain",
            "ssl.keystore.key",
            "ssl.keystore.password",
            "ssl.truststore.certificates",
            "ssl.truststore.password"
    );

    private static final Pattern SECRET_PLACEHOLDER = Pattern.compile("^\\$\\{secret:[^;{}]+;type:[^;{}]+}$");

    private AuditLogCredentialsMasker() {}

    static void maskIntegration(ObjectNode integration) {
        if (IntegrationType.KAFKA.name().equals(integration.path("type").asText())) {
            maskKafkaProperties(integration.path("configuration").path("clientConfiguration").path("otherProperties"));
        }
    }

    static void maskRuleChainMetaData(ObjectNode metaData) {
        for (JsonNode node : metaData.path("nodes")) {
            if (KAFKA_NODE_TYPE.equals(node.path("type").asText())) {
                maskKafkaProperties(node.path("configuration").path("otherProperties"));
            }
        }
    }

    private static void maskKafkaProperties(JsonNode properties) {
        if (!(properties instanceof ObjectNode props)) {
            return;
        }
        for (String key : KAFKA_PASSWORD_PROPERTIES) {
            JsonNode value = props.get(key);
            if (value != null && !value.isNull() && !SECRET_PLACEHOLDER.matcher(value.asText()).matches()) {
                props.put(key, MASK);
            }
        }
    }

}
