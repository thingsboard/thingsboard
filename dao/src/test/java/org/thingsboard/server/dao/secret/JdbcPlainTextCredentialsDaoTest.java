// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.secret;

import org.apache.commons.lang3.RandomStringUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;
import org.thingsboard.server.common.data.secret.PlainTextCredentialPlace;
import org.thingsboard.server.dao.service.AbstractServiceTest;
import org.thingsboard.server.dao.service.DaoSqlTest;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

@DaoSqlTest
public class JdbcPlainTextCredentialsDaoTest extends AbstractServiceTest {

    private static final String[] INTEGRATION_SECRET_PATHS = {
            "MQTT:$.clientConfiguration.credentials.password",
            "MQTT:$.clientConfiguration.credentials.caCert",
            "AWS_KINESIS:$.clientConfiguration.secretAccessKey"
    };
    // test-only class names: never clash with descriptors of real rule nodes
    private static final String NODE_WITH_SECRETS = "test.plaintext.NodeWithSecrets";
    private static final String NODE_WITHOUT_SECRETS = "test.plaintext.NodeWithoutSecrets";

    @Autowired
    private PlainTextCredentialsDao dao;
    @Autowired
    private DataSource dataSource;

    private JdbcTemplate jdbcTemplate;

    private final List<String> fakeValues = new ArrayList<>();
    private final List<String> cleanup = new ArrayList<>();

    @Before
    public void setUpDescriptors() {
        jdbcTemplate = new JdbcTemplate(dataSource);
        insert("component_descriptor", "clazz", NODE_WITH_SECRETS,
                "INSERT INTO component_descriptor (id, created_time, clazz, name, type, has_secrets) VALUES (?, 0, ?, 'with secrets', 'EXTERNAL', true)");
        insert("component_descriptor", "clazz", NODE_WITHOUT_SECRETS,
                "INSERT INTO component_descriptor (id, created_time, clazz, name, type, has_secrets) VALUES (?, 0, ?, 'without secrets', 'EXTERNAL', false)");
    }

    @After
    public void tearDown() {
        for (String statement : cleanup) {
            jdbcTemplate.update(statement);
        }
    }

    @Test
    public void testFindsPlainTextCredentialsInScannedPlaces() {
        String password = fake("Pw", 14);
        String openAiKey = fake("sk-proj-", 48);
        String apiKey = fake("", 32);
        String clientSecret = fake("GOCSPX-", 28);
        String integrationPassword = fake("Im", 14);
        String slackToken = fake("xoxb-" + RandomStringUtils.randomNumeric(12) + "-", 24);
        String vcPassword = fake("Vc", 14);

        UUID chainId = ruleChain(tenantId, "Root");
        UUID mailNodeId = ruleNode(chainId, NODE_WITH_SECRETS, "Send mail", Map.of("smtpHost", "smtp.example.com", "username", "alerts", "password", password));
        ruleNode(chainId, NODE_WITH_SECRETS, "REST via secret", Map.of(
                "headers", Map.of("Authorization", "Bearer ${secret:token;type:TEXT}", "X-Trace", "$[traceId]", "X-Key", "${keyFromMetadata}"),
                "password", "   ", "tokenUri", "https://idp.example.com/token", "privateKeyFileName", "key.pem"));
        ruleNode(chainId, NODE_WITH_SECRETS, "Mapping", Map.of("dataMapping", Map.of("apiToken", "apiTokenAttr")));
        ruleNode(chainId, NODE_WITHOUT_SECRETS, "Script", Map.of("script", "var k = '" + openAiKey + "';", "password", password));

        UUID converterId = converter(tenantId);
        UUID mqttId = integration(tenantId, converterId, "MQTT broker", "MQTT", Map.of("clientConfiguration",
                Map.of("credentials", Map.of("type", "basic", "username", "tb", "password", integrationPassword))));
        integration(tenantId, converterId, "MQTT via secret", "MQTT", Map.of("clientConfiguration",
                Map.of("credentials", Map.of("type", "basic", "password", "${secret:mqtt;type:TEXT}"))));
        // a public CA certificate in a secret field is not a credential
        integration(tenantId, converterId, "MQTT with CA", "MQTT", Map.of("clientConfiguration",
                Map.of("credentials", Map.of("type", "cert.PEM", "caCert", "-----BEGIN CERTIFICATE-----\nMIIBszCCAVmgAwIBAgIUQ\n-----END CERTIFICATE-----"))));
        // findings in Edge rule chains are marked, so the UI opens the Edge rule chain editor
        UUID edgeChainId = ruleChain(tenantId, "Edge root", "EDGE");
        UUID edgeNodeId = ruleNode(edgeChainId, NODE_WITH_SECRETS, "Edge mail", Map.of("password", password));
        // a credential-like key outside of the @TemplateField(secret = true) paths is not a finding for integrations
        integration(tenantId, converterId, "HTTP", "HTTP", Map.of("clientConfiguration", Map.of("headersFilter", Map.of("X-Auth-Token", apiKey))));

        UUID aiModelId = aiModel(tenantId, "GPT", Map.of("provider", "OPENAI", "providerConfig", Map.of("apiKey", openAiKey)));
        aiModel(tenantId, "GPT via secret", Map.of("provider", "OPENAI", "providerConfig", Map.of("apiKey", "${secret:gpt;type:TEXT}")));
        UUID oauth2ClientId = oauth2Client(tenantId, "Google SSO", clientSecret);
        adminSettings(tenantId, "notifications", Map.of("deliveryMethodsConfigs", Map.of("SLACK", Map.of("botToken", slackToken))));
        adminSettings(tenantId, "entitiesVersionControl", Map.of("repositoryUri", "https://git.example.com/r.git", "username", "git",
                "password", vcPassword, "privateKeyFileName", "id_rsa"));

        List<PlainTextCredentialFinding> findings = dao.findPlainTextCredentials(tenantId, INTEGRATION_SECRET_PATHS, 30_000);

        assertThat(findings)
                .extracting(PlainTextCredentialFinding::getPlace, PlainTextCredentialFinding::getEntityId,
                        PlainTextCredentialFinding::getRuleNodeId, PlainTextCredentialFinding::getPath)
                .containsExactlyInAnyOrder(
                        tuple(PlainTextCredentialPlace.RULE_NODE, chainId, mailNodeId, "$.password"),
                        tuple(PlainTextCredentialPlace.RULE_NODE, edgeChainId, edgeNodeId, "$.password"),
                        tuple(PlainTextCredentialPlace.INTEGRATION, mqttId, null, "$.clientConfiguration.credentials.password"),
                        tuple(PlainTextCredentialPlace.AI_MODEL, aiModelId, null, "$.providerConfig.apiKey"),
                        tuple(PlainTextCredentialPlace.OAUTH2_CLIENT, oauth2ClientId, null, "$.clientSecret"),
                        tuple(PlainTextCredentialPlace.NOTIFICATION_SETTINGS, null, null, "$.deliveryMethodsConfigs.SLACK.botToken"),
                        tuple(PlainTextCredentialPlace.VERSION_CONTROL_SETTINGS, null, null, "$.password"));
        assertThat(findings).filteredOn(f -> f.getPlace() == PlainTextCredentialPlace.RULE_NODE && f.getEntityId().equals(edgeChainId))
                .singleElement().satisfies(f -> assertThat(f.isEdgeTemplate()).isTrue());
        assertThat(findings).filteredOn(f -> !edgeChainId.equals(f.getEntityId()))
                .noneMatch(PlainTextCredentialFinding::isEdgeTemplate);
        assertThat(findings).filteredOn(f -> f.getPlace() == PlainTextCredentialPlace.RULE_NODE && f.getEntityId().equals(chainId))
                .singleElement().satisfies(f -> {
                    assertThat(f.getEntityName()).isEqualTo("Root");
                    assertThat(f.getRuleNodeName()).isEqualTo("Send mail");
                });
        assertNoValueLeaks(findings);
    }

    @Test
    public void testFindsKnownKeyFormatsAnywhereInIntegrationConfiguration() {
        String anthropicKey = "sk-ant-api03-" + RandomStringUtils.randomAlphanumeric(93) + "AA";
        fakeValues.add(anthropicKey);
        UUID integrationId = integration(tenantId, converter(tenantId), "HTTP uplink", "HTTP",
                Map.of("headersFilter", Map.of("x-api-key", anthropicKey)));

        assertThat(dao.findPlainTextCredentials(tenantId, INTEGRATION_SECRET_PATHS, 30_000))
                .extracting(PlainTextCredentialFinding::getEntityId, PlainTextCredentialFinding::getPath)
                .containsExactly(tuple(integrationId, "$.headersFilter.x-api-key"));
    }

    @Test
    public void testOtherTenantsAndSystemAreNotIncluded() {
        TenantId otherTenantId = TenantId.fromUUID(UUID.randomUUID());
        UUID otherChainId = ruleChain(otherTenantId, "Other");
        ruleNode(otherChainId, NODE_WITH_SECRETS, "Other mail", Map.of("password", fake("Pw", 14)));

        assertThat(dao.findPlainTextCredentials(tenantId, INTEGRATION_SECRET_PATHS, 30_000)).isEmpty();
        assertThat(dao.findPlainTextCredentials(otherTenantId, INTEGRATION_SECRET_PATHS, 30_000)).hasSize(1);
    }

    @Test
    public void testDefaultSystemSettingsHaveNoFindings() {
        // test system-data.sql: mail settings with an empty password and jwt settings (not a Secret storage field)
        assertThat(dao.findPlainTextCredentials(TenantId.SYS_TENANT_ID, INTEGRATION_SECRET_PATHS, 30_000)).isEmpty();
    }

    @Test
    public void testScansOnlyValuesThatSecretReferencesCanReplace() {
        // SecretConfigurationService resolves through JacksonUtil.replaceAll: string values only, and inside arrays only
        // string and object elements. Anything else could not hold a ${secret:} reference, so it is never a finding.
        String password = fake("Pw", 14);
        String openAiKey = fake("sk-proj-", 48);
        String slackToken = fake("xoxb-" + RandomStringUtils.randomNumeric(12) + "-", 24);
        String doc = JacksonUtil.toString(Map.of(
                "password", 12345678,
                "servers", List.of(Map.of("password", password)),
                "tokens", List.of(slackToken),
                "nested", List.of(List.of(openAiKey))));

        List<String> paths = jdbcTemplate.queryForList("SELECT path FROM plain_cred_scan_doc(?, NULL::text[], false)", String.class, doc);

        assertThat(paths).containsExactlyInAnyOrder("$.servers[0].password", "$.tokens[0]");
    }

    @Test
    public void testKeyPrefilterCoversEveryCredentialKeyword() {
        // the prefilter skips documents before plain_cred_is_credential_field runs: a keyword it misses is never found
        List<String> keys = new ArrayList<>(jdbcTemplate.queryForList(
                "SELECT replace(replace(k, '^', ''), '$', '') FROM regexp_split_to_table(plain_cred_field_keywords(), '\\|') k", String.class));
        assertThat(keys).contains("password", "apikey", "pass");
        // keys as they appear in configurations: with separators and in camel case
        keys.addAll(List.of("api_key", "x-api-key", "access.key", "private-key", "sas_key", "connection_string",
                "service_account_key", "security-header", "signing_key", "clientSecret", "Authorization", "pass_phrase", "pass-phrase"));
        for (String key : keys) {
            Boolean field = jdbcTemplate.queryForObject("SELECT plain_cred_is_credential_field(?)", Boolean.class, key);
            Boolean prefiltered = jdbcTemplate.queryForObject("SELECT ('{\"' || ? || '\": \"x\"}') ~* plain_cred_key_prefilter()", Boolean.class, key);
            assertThat(field).as("credential field: %s", key).isTrue();
            assertThat(prefiltered).as("prefilter: %s", key).isTrue();
        }
    }

    private void assertNoValueLeaks(List<PlainTextCredentialFinding> findings) {
        String serialized = JacksonUtil.toString(findings);
        for (String value : fakeValues) {
            assertThat(serialized).doesNotContain(value);
        }
    }

    private String fake(String prefix, int length) {
        String value = prefix + RandomStringUtils.randomAlphanumeric(length);
        fakeValues.add(value);
        return value;
    }

    private void insert(String table, String keyColumn, String key, String sql) {
        jdbcTemplate.update(sql, UUID.randomUUID(), key);
        cleanup.add("DELETE FROM " + table + " WHERE " + keyColumn + " = '" + key + "'");
    }

    private UUID insertWithId(String table, String sql, Object... args) {
        UUID id = UUID.randomUUID();
        Object[] all = new Object[args.length + 1];
        all[0] = id;
        System.arraycopy(args, 0, all, 1, args.length);
        jdbcTemplate.update(sql, all);
        cleanup.add(0, "DELETE FROM " + table + " WHERE id = '" + id + "'");
        return id;
    }

    private UUID ruleChain(TenantId tenantId, String name) {
        return ruleChain(tenantId, name, "CORE");
    }

    private UUID ruleChain(TenantId tenantId, String name, String type) {
        return insertWithId("rule_chain", "INSERT INTO rule_chain (id, created_time, name, type, tenant_id) VALUES (?, 0, ?, ?, ?)",
                name, type, tenantId.getId());
    }

    private UUID ruleNode(UUID chainId, String type, String name, Map<String, ?> configuration) {
        return insertWithId("rule_node", "INSERT INTO rule_node (id, created_time, rule_chain_id, type, name, configuration) VALUES (?, 0, ?, ?, ?, ?)",
                chainId, type, name, JacksonUtil.toString(configuration));
    }

    private UUID converter(TenantId tenantId) {
        return insertWithId("converter", "INSERT INTO converter (id, created_time, name, type, tenant_id, configuration) VALUES (?, 0, ?, 'UPLINK', ?, '{}')",
                "Converter " + UUID.randomUUID(), tenantId.getId());
    }

    private UUID integration(TenantId tenantId, UUID converterId, String name, String type, Map<String, ?> configuration) {
        return insertWithId("integration", "INSERT INTO integration (id, created_time, name, type, tenant_id, enabled, configuration, routing_key, converter_id) " +
                        "VALUES (?, 0, ?, ?, ?, true, ?, ?, ?)",
                name, type, tenantId.getId(), JacksonUtil.toString(configuration), UUID.randomUUID().toString(), converterId);
    }

    private UUID aiModel(TenantId tenantId, String name, Map<String, ?> configuration) {
        return insertWithId("ai_model", "INSERT INTO ai_model (id, created_time, tenant_id, name, configuration) VALUES (?, 0, ?, ?, ?::jsonb)",
                tenantId.getId(), name, JacksonUtil.toString(configuration));
    }

    private UUID oauth2Client(TenantId tenantId, String title, String clientSecret) {
        return insertWithId("oauth2_client", "INSERT INTO oauth2_client (id, created_time, tenant_id, title, client_id, client_secret) VALUES (?, 0, ?, ?, 'client-id', ?)",
                tenantId.getId(), title, clientSecret);
    }

    private void adminSettings(TenantId tenantId, String key, Map<String, ?> value) {
        insertWithId("admin_settings", "INSERT INTO admin_settings (id, created_time, tenant_id, key, json_value) VALUES (?, 0, ?, ?, ?)",
                tenantId.getId(), key, JacksonUtil.toString(value));
    }

}
