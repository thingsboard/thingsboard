// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.secret.plaintext;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.notification.rule.trigger.config.NotificationRuleTriggerType;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;
import org.thingsboard.server.common.data.secret.PlainTextCredentialPlace;
import org.thingsboard.server.common.data.secret.PlainTextCredentialsCheckResult;
import org.thingsboard.server.dao.notification.NotificationRuleService;
import org.thingsboard.server.dao.secret.PlainTextCredentialsDao;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.service.notification.rule.cache.NotificationRulesCache;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/**
 * Runs the plain-text credentials check and keeps the result of the last check per tenant in admin settings
 * (key {@value #RESULT_SETTINGS_KEY}): locations only, never values.
 */
@Service
@RequiredArgsConstructor
public class PlainTextCredentialsService {

    public static final String RESULT_SETTINGS_KEY = "plainTextCredentials";
    static final int MAX_STORED_FINDINGS = 1000;

    private final PlainTextCredentialsDao plainTextCredentialsDao;
    private final IntegrationSecretPaths integrationSecretPaths;
    private final AdminSettingsService adminSettingsService;
    private final NotificationRulesCache notificationRulesCache;
    private final NotificationRuleService notificationRuleService;

    @Value("${security.plain_text_credentials_check.enabled:false}")
    private boolean checkEnabled;
    @Value("${security.plain_text_credentials_check.query_timeout_ms:30000}")
    private long queryTimeoutMs;

    /** Runs the check for one tenant, or for the system (SYS_TENANT_ID), and stores the result. */
    public List<PlainTextCredentialFinding> check(TenantId tenantId) {
        List<PlainTextCredentialFinding> findings = plainTextCredentialsDao.findPlainTextCredentials(tenantId, integrationSecretPaths.get(), queryTimeoutMs);
        saveResult(tenantId, findings, System.currentTimeMillis());
        return findings;
    }

    /** For page requests: uses the shared notification rules cache. */
    public boolean isRuleEnabled(TenantId tenantId) {
        return !notificationRulesCache.getEnabled(tenantId, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS).isEmpty();
    }

    /**
     * For the scheduled check: reads the database, so walking all tenants does not fill the shared notification
     * rules cache and evict the entries that the rule processor needs.
     */
    public boolean isRuleEnabledInDb(TenantId tenantId) {
        return !notificationRuleService.findEnabledNotificationRulesByTenantIdAndTriggerType(tenantId, NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS).isEmpty();
    }

    /** Result of the last check; no database scan. */
    public PlainTextCredentialsCheckResult getLastResult(TenantId tenantId) {
        PlainTextCredentialsCheckResult result = PlainTextCredentialsCheckResult.builder()
                .active(checkEnabled && isRuleEnabled(tenantId))
                .findings(Collections.emptyMap())
                .build();
        AdminSettings settings = adminSettingsService.findAdminSettingsByTenantIdAndKey(tenantId, RESULT_SETTINGS_KEY);
        if (settings != null && settings.getJsonValue() != null) {
            JsonNode json = settings.getJsonValue();
            result.setCheckedTs(json.path("checkedTs").asLong());
            result.setCount(json.path("count").asInt());
            List<PlainTextCredentialFinding> findings = JacksonUtil.convertValue(json.path("findings"),
                    new TypeReference<>() {});
            result.setFindings(group(findings != null ? findings : List.of()));
        }
        return result;
    }

    /**
     * Keeps only the findings whose place the caller may read, so a user never sees the names or ids of entities
     * hidden from them by their roles. {@code count} drops by the number of hidden findings; when every finding is
     * hidden the result is marked inactive, so the UI does not show a count the user cannot open.
     */
    public PlainTextCredentialsCheckResult filterVisible(PlainTextCredentialsCheckResult result,
                                                         Predicate<PlainTextCredentialPlace> visible) {
        Map<PlainTextCredentialPlace, List<PlainTextCredentialFinding>> findings = result.getFindings();
        if (findings == null || findings.isEmpty()) {
            return result;
        }
        Map<PlainTextCredentialPlace, List<PlainTextCredentialFinding>> visibleFindings = new EnumMap<>(PlainTextCredentialPlace.class);
        int hidden = 0;
        for (Map.Entry<PlainTextCredentialPlace, List<PlainTextCredentialFinding>> entry : findings.entrySet()) {
            if (visible.test(entry.getKey())) {
                visibleFindings.put(entry.getKey(), entry.getValue());
            } else {
                hidden += entry.getValue().size();
            }
        }
        if (hidden == 0) {
            return result;
        }
        result.setFindings(visibleFindings);
        result.setCount(Math.max(result.getCount() - hidden, 0));
        if (visibleFindings.isEmpty()) {
            result.setActive(false);
            result.setCount(0);
        }
        return result;
    }

    void saveResult(TenantId tenantId, List<PlainTextCredentialFinding> findings, long checkedTs) {
        AdminSettings settings = adminSettingsService.findAdminSettingsByTenantIdAndKey(tenantId, RESULT_SETTINGS_KEY);
        if (settings == null) {
            settings = new AdminSettings();
            settings.setTenantId(tenantId);
            settings.setKey(RESULT_SETTINGS_KEY);
        }
        ObjectNode json = JacksonUtil.newObjectNode()
                .put("checkedTs", checkedTs)
                .put("count", findings.size());
        json.set("findings", JacksonUtil.valueToTree(findings.subList(0, Math.min(findings.size(), MAX_STORED_FINDINGS))));
        settings.setJsonValue(json);
        adminSettingsService.saveAdminSettings(tenantId, settings);
    }

    private static Map<PlainTextCredentialPlace, List<PlainTextCredentialFinding>> group(List<PlainTextCredentialFinding> findings) {
        return findings.stream().collect(Collectors.groupingBy(PlainTextCredentialFinding::getPlace,
                () -> new EnumMap<>(PlainTextCredentialPlace.class), Collectors.toList()));
    }

}
