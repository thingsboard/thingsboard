// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.secret.plaintext;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.ai.AiModel;
import org.thingsboard.server.common.data.ai.model.chat.GoogleAiGeminiChatModelConfig;
import org.thingsboard.server.common.data.ai.model.chat.OpenAiChatModelConfig;
import org.thingsboard.server.common.data.ai.provider.GoogleAiGeminiProviderConfig;
import org.thingsboard.server.common.data.ai.provider.OpenAiProviderConfig;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.rule.engine.mail.TbSendEmailNode;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.notification.Notification;
import org.thingsboard.server.common.data.notification.template.NotificationTemplate;
import org.thingsboard.server.common.data.notification.rule.trigger.config.EntityActionNotificationRuleTriggerConfig;
import org.thingsboard.server.common.data.notification.NotificationDeliveryMethod;
import org.thingsboard.server.common.data.notification.NotificationType;
import org.thingsboard.server.common.data.notification.rule.NotificationRule;
import org.thingsboard.server.common.data.notification.rule.trigger.config.NotificationRuleTriggerType;
import org.thingsboard.server.common.data.notification.rule.trigger.config.PlainTextCredentialsNotificationRuleTriggerConfig;
import org.thingsboard.server.common.data.notification.rule.trigger.config.RateLimitsNotificationRuleTriggerConfig;
import org.thingsboard.server.common.data.notification.targets.NotificationTarget;
import org.thingsboard.server.common.data.notification.targets.platform.SystemAdministratorsFilter;
import org.thingsboard.server.common.data.notification.targets.platform.TenantAdministratorsFilter;
import org.thingsboard.server.common.data.notification.targets.platform.UsersFilterType;
import org.thingsboard.server.common.data.rule.RuleChain;
import org.thingsboard.server.common.data.rule.RuleChainMetaData;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.common.data.secret.PlainTextCredentialPlace;
import org.thingsboard.server.common.data.secret.PlainTextCredentialsCheckResult;
import org.thingsboard.server.dao.notification.DefaultNotifications;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.service.install.lts.V4_4_2_1Migration;
import org.thingsboard.server.service.notification.AbstractNotificationApiTest;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
@TestPropertySource(properties = {
        "security.plain_text_credentials_check.enabled=true",
        // keep the scheduler out of the way: the tests call the check directly
        "security.plain_text_credentials_check.tick_ms=86400000000"
})
public class PlainTextCredentialsApiTest extends AbstractNotificationApiTest {

    @Autowired
    private CredentialScanService scanService;
    @Autowired
    private AdminSettingsService adminSettingsService;
    @Autowired
    private V4_4_2_1Migration migration;

    private String fakePassword;

    @Before
    public void setUp() throws Exception {
        ReflectionTestUtils.setField(scanService, "maxRows", 10);
        adminSettingsService.deleteAdminSettingsByTenantIdAndKey(TenantId.SYS_TENANT_ID, CredentialScanService.STATE_SETTINGS_KEY);
        fakePassword = "Fake" + RandomStringUtils.randomAlphanumeric(20);
        loginTenantAdmin();
    }

    @Test
    public void testPlainTextUsages_returnsLastCheckResultOfOwnTenantOnly_neverValues() throws Exception {
        RuleChainId ruleChainId = createRuleChain("Mail chain", "Send mail", JacksonUtil.newObjectNode()
                .put("smtpHost", "smtp.example.com")
                .put("username", "alerts")
                .put("password", fakePassword));
        createRuleChain("Mail chain via secret", "Send mail via secret", JacksonUtil.newObjectNode()
                .put("smtpHost", "smtp.example.com")
                .put("password", "${secret:smtp;type:TEXT}"));

        // no enabled rule: not active, nothing checked
        PlainTextCredentialsCheckResult result = doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class);
        assertThat(result.isActive()).isFalse();
        assertThat(result.getCheckedTs()).isNull();

        createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(), "Subject", "Text",
                createNotificationTarget(tenantAdminUserId).getId());
        result = doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class);
        assertThat(result.isActive()).isTrue();
        assertThat(result.getCheckedTs()).isNull(); // the request itself never runs a check

        assertThat(scanService.checkTenant(tenantId)).isTrue();
        String body = doGet("/api/secret/plainTextUsages", String.class);
        assertThat(body).doesNotContain(fakePassword);
        result = JacksonUtil.fromString(body, PlainTextCredentialsCheckResult.class);
        assertThat(result.getCheckedTs()).isNotNull();
        assertThat(result.getCount()).isEqualTo(1);
        assertThat(result.getFindings()).containsOnlyKeys(PlainTextCredentialPlace.RULE_NODE);
        assertThat(result.getFindings().get(PlainTextCredentialPlace.RULE_NODE)).singleElement().satisfies(finding -> {
            assertThat(finding.getEntityId()).isEqualTo(ruleChainId.getId());
            assertThat(finding.getEntityName()).isEqualTo("Mail chain");
            assertThat(finding.getRuleNodeName()).isEqualTo("Send mail");
            assertThat(finding.getPath()).isEqualTo("$.password");
        });

        loginSysAdmin();
        assertThat(doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class).getFindings())
                .doesNotContainKey(PlainTextCredentialPlace.RULE_NODE);

        loginDifferentTenant();
        assertThat(doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class).getFindings()).isEmpty();
        deleteDifferentTenant();

        loginCustomerUser();
        doGet("/api/secret/plainTextUsages").andExpect(status().isForbidden());
    }

    @Test
    public void testPlainTextUsages_showsOnlyPlacesTheUserCanRead() throws Exception {
        createRuleChain("Mail chain", "Send mail", JacksonUtil.newObjectNode().put("password", fakePassword));
        AiModel aiModel = new AiModel();
        aiModel.setName("Gemini model");
        aiModel.setConfiguration(new GoogleAiGeminiChatModelConfig(new GoogleAiGeminiProviderConfig(fakePassword),
                "gemini-2.0", 0.2, 0.8, 40, null, null, 1024, 10, 3));
        doPost("/api/ai/model", aiModel, AiModel.class);
        createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(), "Subject", "Text",
                createNotificationTarget(tenantAdminUserId).getId());
        assertThat(scanService.checkTenant(tenantId)).isTrue();
        PlainTextCredentialsCheckResult result = doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class);
        assertThat(result.getFindings()).containsOnlyKeys(PlainTextCredentialPlace.RULE_NODE, PlainTextCredentialPlace.AI_MODEL);
        assertThat(result.getCount()).isEqualTo(2);

        // secrets only: nothing is visible, so the button is hidden and no name leaks
        loginAsRestrictedTenantAdmin(tenantId, Map.of(Resource.SECRET, List.of(Operation.READ)));
        String body = doGet("/api/secret/plainTextUsages", String.class);
        assertThat(body).doesNotContain("Mail chain").doesNotContain("Send mail").doesNotContain("Gemini model");
        result = JacksonUtil.fromString(body, PlainTextCredentialsCheckResult.class);
        assertThat(result.isActive()).isFalse();
        assertThat(result.getCount()).isZero();
        assertThat(result.getFindings()).isEmpty();

        // secrets and rule chains: only the rule node finding, and the count matches it
        loginTenantAdmin();
        loginAsRestrictedTenantAdmin(tenantId, Map.of(Resource.SECRET, List.of(Operation.READ),
                Resource.RULE_CHAIN, List.of(Operation.READ)));
        body = doGet("/api/secret/plainTextUsages", String.class);
        assertThat(body).doesNotContain("Gemini model");
        result = JacksonUtil.fromString(body, PlainTextCredentialsCheckResult.class);
        assertThat(result.isActive()).isTrue();
        assertThat(result.getCount()).isEqualTo(1);
        assertThat(result.getFindings()).containsOnlyKeys(PlainTextCredentialPlace.RULE_NODE);
    }

    @Test
    public void testAiModelProviderUrl_withSecretReference_canBeSaved() throws Exception {
        // a user:pass@ URL is reported by the check, so its fix (a reference in the URL) must be accepted on save
        AiModel aiModel = new AiModel();
        aiModel.setName("OpenAI compatible");
        aiModel.setConfiguration(OpenAiChatModelConfig.builder()
                .providerConfig(new OpenAiProviderConfig("https://llm:${secret:llmPassword;type:TEXT}@llm.example.com/v1", "${secret:llmKey;type:TEXT}"))
                .modelId("gpt-4o")
                .build());
        doPost("/api/ai/model", aiModel).andExpect(status().isOk());

        // a URL without a reference is still validated on save
        aiModel.setName("Broken URL");
        aiModel.setConfiguration(OpenAiChatModelConfig.builder()
                .providerConfig(new OpenAiProviderConfig("https://llm.example.com/v1/{model}", "${secret:llmKey;type:TEXT}"))
                .modelId("gpt-4o")
                .build());
        doPost("/api/ai/model", aiModel).andExpect(status().isBadRequest());
    }

    @Test
    public void testScheduledCheck_runsOncePerInterval_usingStoredLastRunTime() throws Exception {
        createRuleChain("Mail chain", "Send mail", JacksonUtil.newObjectNode().put("password", fakePassword));
        createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(), "Subject", "Text",
                createNotificationTarget(tenantAdminUserId).getId());

        scanService.scheduledCheck();
        long lastRunTs = scanService.getLastRunTs();
        assertThat(lastRunTs).isPositive();
        Long checkedTs = doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class).getCheckedTs();
        assertThat(checkedTs).isNotNull();

        // a restart or the next tick within the interval does not run the check again
        scanService.scheduledCheck();
        assertThat(scanService.getLastRunTs()).isEqualTo(lastRunTs);
        assertThat(doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class).getCheckedTs()).isEqualTo(checkedTs);

        // once the interval has passed, it runs
        scanService.saveLastRunTs(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(2));
        scanService.scheduledCheck();
        assertThat(scanService.getLastRunTs()).isGreaterThanOrEqualTo(lastRunTs);
        assertThat(doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class).getCheckedTs()).isGreaterThanOrEqualTo(checkedTs);
    }

    @Test
    public void testScan_notifiesWhileRuleEnabled_andNothingWhenDisabledOrDeleted() throws Exception {
        createRuleChain("Mail chain", "Send mail", JacksonUtil.newObjectNode().put("password", fakePassword));
        NotificationTarget target = createNotificationTarget(tenantAdminUserId);
        NotificationRule rule = createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(),
                "Credentials saved as plain text", "${count} credential(s): ${findings}", target.getId());

        assertThat(scanService.checkTenant(tenantId)).isTrue();
        List<Notification> notifications = await().atMost(TIMEOUT, TimeUnit.SECONDS)
                .until(() -> getMyNotifications(false, 10).stream()
                        .filter(n -> n.getType() == NotificationType.PLAIN_TEXT_CREDENTIALS).toList(), list -> list.size() == 1);
        assertThat(notifications.get(0).getText()).isEqualTo("1 credential(s): Rule node 'Send mail' in 'Mail chain'");
        assertThat(JacksonUtil.toString(notifications.get(0))).doesNotContain(fakePassword);

        rule.setEnabled(false);
        saveNotificationRule(rule);
        assertThat(scanService.checkTenant(tenantId)).isFalse();

        rule.setEnabled(true);
        rule = saveNotificationRule(rule);
        doDelete("/api/notification/rule/" + rule.getId()).andExpect(status().isOk());
        awaitNotificationRulesCacheUpdate(tenantId, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS);
        assertThat(scanService.checkTenant(tenantId)).isFalse();

        TimeUnit.SECONDS.sleep(2);
        assertThat(getMyNotifications(false, 10).stream()
                .filter(n -> n.getType() == NotificationType.PLAIN_TEXT_CREDENTIALS)).hasSize(1);
    }

    @Test
    public void testScan_findingsTextIsLimitedToMaxRows() throws Exception {
        ReflectionTestUtils.setField(scanService, "maxRows", 1);
        createRuleChain("Chain A", "Mail A", JacksonUtil.newObjectNode().put("password", fakePassword));
        createRuleChain("Chain B", "Mail B", JacksonUtil.newObjectNode().put("password", fakePassword + "b"));
        createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(),
                "Subject", "${count}: ${findings}", createNotificationTarget(tenantAdminUserId).getId());

        scanService.checkTenant(tenantId);
        Notification notification = await().atMost(TIMEOUT, TimeUnit.SECONDS)
                .until(() -> getMyNotifications(false, 10).stream()
                        .filter(n -> n.getType() == NotificationType.PLAIN_TEXT_CREDENTIALS).findFirst().orElse(null), n -> n != null);
        assertThat(notification.getText()).isEqualTo("2: Rule node 'Mail A' in 'Chain A' and 1 more");
    }

    @Test
    public void testRuleWithPlainTextCredentialsTrigger_canBeSavedBySysadminAndTenantAdmin() throws Exception {
        NotificationRule tenantRule = createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(),
                "Subject", "Text", createNotificationTarget(tenantAdminUserId).getId());
        assertThat(tenantRule.getTenantId()).isEqualTo(tenantId);

        loginSysAdmin();
        NotificationRule systemRule = createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(),
                "Subject", "Text", createNotificationTarget(new SystemAdministratorsFilter()).getId());
        assertThat(systemRule.getTenantId()).isEqualTo(TenantId.SYS_TENANT_ID);

        // system-only triggers are still rejected for tenant admins
        loginTenantAdmin();
        NotificationRule rateLimitsRule = new NotificationRule();
        rateLimitsRule.setName("Rate limits");
        rateLimitsRule.setTemplateId(tenantRule.getTemplateId());
        rateLimitsRule.setTriggerType(NotificationRuleTriggerType.RATE_LIMITS);
        rateLimitsRule.setTriggerConfig(new RateLimitsNotificationRuleTriggerConfig());
        rateLimitsRule.setRecipientsConfig(tenantRule.getRecipientsConfig());
        doPost("/api/notification/rule", rateLimitsRule).andExpect(status().isBadRequest());
    }

    @Test
    public void testMigration_createsDefaultsOnce_andDoesNotRestoreDeletedRule() throws Exception {
        loginSysAdmin();
        createNotificationTarget(new SystemAdministratorsFilter());
        loginTenantAdmin();
        createNotificationTarget(new TenantAdministratorsFilter());

        migration.apply();
        migration.applyAfterCommit();
        migration.apply();
        migration.applyAfterCommit();

        assertThat(countTemplates(TenantId.SYS_TENANT_ID)).isEqualTo(1);
        assertThat(countTemplates(tenantId)).isEqualTo(1);
        List<NotificationRule> tenantRules = notificationRuleService.findEnabledNotificationRulesByTenantIdAndTriggerType(tenantId, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS);
        assertThat(tenantRules).singleElement().satisfies(rule ->
                assertThat(rule.getName()).isEqualTo(DefaultNotifications.plainTextCredentials.getRule().getName()));
        assertThat(notificationRuleService.findEnabledNotificationRulesByTenantIdAndTriggerType(TenantId.SYS_TENANT_ID, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS)).hasSize(1);

        doDelete("/api/notification/rule/" + tenantRules.get(0).getId()).andExpect(status().isOk());
        migration.applyAfterCommit();
        assertThat(notificationRuleService.findEnabledNotificationRulesByTenantIdAndTriggerType(tenantId, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS)).isEmpty();
    }

    @Test
    public void testMigration_tenantAlreadyUsesDefaultNames_getsNumberedNames() throws Exception {
        loginTenantAdmin();
        NotificationTarget target = createNotificationTarget(new TenantAdministratorsFilter());
        // the tenant's own template and rule (another trigger) happen to have the default names
        NotificationTemplate ownTemplate = createNotificationTemplate(NotificationType.GENERAL, "Subject", "Text", NotificationDeliveryMethod.WEB);
        ownTemplate.setName(DefaultNotifications.plainTextCredentials.getName());
        saveNotificationTemplate(ownTemplate);
        NotificationRule ownRule = createNotificationRule(new EntityActionNotificationRuleTriggerConfig(), "Subject", "Text", target.getId());
        ownRule.setName(DefaultNotifications.plainTextCredentials.getRule().getName());
        saveNotificationRule(ownRule);

        migration.applyAfterCommit();

        List<NotificationRule> rules = notificationRuleService.findEnabledNotificationRulesByTenantIdAndTriggerType(tenantId, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS);
        assertThat(rules).singleElement().satisfies(rule -> {
            assertThat(rule.getName()).isEqualTo(DefaultNotifications.plainTextCredentials.getRule().getName() + " (2)");
            assertThat(notificationTemplateService.findNotificationTemplateById(tenantId, rule.getTemplateId()).getName())
                    .isEqualTo(DefaultNotifications.plainTextCredentials.getName() + " (2)");
        });
    }

    @Test
    public void testMigration_createsMissingTenantAdministratorsTarget() throws Exception {
        // the tenant deleted its "Tenant administrators" target: the rule must still be created, with a new target
        loginTenantAdmin();
        notificationTargetService.findNotificationTargetsByTenantIdAndUsersFilterType(tenantId, UsersFilterType.TENANT_ADMINISTRATORS)
                .forEach(target -> notificationTargetService.deleteNotificationTargetById(tenantId, target.getId()));

        migration.applyAfterCommit();

        // same target a new tenant gets (DefaultNotificationSettingsService)
        assertThat(notificationTargetService.findNotificationTargetsByTenantIdAndUsersFilterType(tenantId, UsersFilterType.TENANT_ADMINISTRATORS))
                .singleElement()
                .satisfies(target -> {
                    assertThat(target.getName()).isEqualTo(DefaultNotifications.TENANT_ADMINISTRATORS_TARGET_NAME);
                    assertThat(target.getConfiguration().getDescription()).isEqualTo(DefaultNotifications.TENANT_ADMINISTRATORS_TARGET_DESCRIPTION);
                });
        assertThat(notificationRuleService.findEnabledNotificationRulesByTenantIdAndTriggerType(tenantId, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS)).hasSize(1);
    }

    @Test
    public void testCheckResultAndState_notAvailableThroughGenericAdminSettingsApi() throws Exception {
        createRuleChain("Mail chain", "Send mail", JacksonUtil.newObjectNode().put("password", fakePassword));
        createNotificationRule(new PlainTextCredentialsNotificationRuleTriggerConfig(), "Subject", "Text",
                createNotificationTarget(tenantAdminUserId).getId());
        scanService.scheduledCheck(); // stores the tenant result and the run state
        Long checkedTs = doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class).getCheckedTs();
        assertThat(checkedTs).isNotNull();

        for (String key : List.of(PlainTextCredentialsService.RESULT_SETTINGS_KEY, CredentialScanService.STATE_SETTINGS_KEY)) {
            AdminSettings tampered = new AdminSettings();
            tampered.setKey(key);
            tampered.setJsonValue(JacksonUtil.newObjectNode().put("checkedTs", 1).put("count", 0).set("findings", JacksonUtil.newArrayNode()));

            loginTenantAdmin();
            doGet("/api/admin/settings/" + key).andExpect(status().isBadRequest());
            doPost("/api/admin/settings", tampered).andExpect(status().isBadRequest());

            loginSysAdmin();
            doGet("/api/admin/settings/" + key).andExpect(status().isBadRequest());
            doPost("/api/admin/settings", tampered).andExpect(status().isBadRequest());
        }

        // the stored result is unchanged
        loginTenantAdmin();
        PlainTextCredentialsCheckResult result = doGet("/api/secret/plainTextUsages", PlainTextCredentialsCheckResult.class);
        assertThat(result.getCheckedTs()).isEqualTo(checkedTs);
        assertThat(result.getCount()).isEqualTo(1);
    }

    private int countTemplates(TenantId tenantId) {
        return notificationTemplateService.countNotificationTemplatesByTenantIdAndNotificationTypes(tenantId, List.of(NotificationType.PLAIN_TEXT_CREDENTIALS));
    }

    private RuleChainId createRuleChain(String chainName, String nodeName, JsonNode configuration) {
        RuleChain ruleChain = new RuleChain();
        ruleChain.setName(chainName);
        RuleChain savedChain = doPost("/api/ruleChain", ruleChain, RuleChain.class);

        RuleNode ruleNode = new RuleNode();
        ruleNode.setName(nodeName);
        ruleNode.setType(TbSendEmailNode.class.getName());
        ruleNode.setConfiguration(configuration);
        RuleChainMetaData metaData = new RuleChainMetaData();
        metaData.setRuleChainId(savedChain.getId());
        metaData.setFirstNodeIndex(0);
        metaData.setNodes(List.of(ruleNode));
        doPost("/api/ruleChain/metadata", metaData, RuleChainMetaData.class);
        return savedChain.getId();
    }

}
