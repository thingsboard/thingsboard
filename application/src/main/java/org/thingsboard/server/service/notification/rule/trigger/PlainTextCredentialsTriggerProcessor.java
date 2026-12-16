// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.notification.rule.trigger;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.Tenant;
import org.thingsboard.server.common.data.notification.info.PlainTextCredentialsNotificationInfo;
import org.thingsboard.server.common.data.notification.info.RuleOriginatedNotificationInfo;
import org.thingsboard.server.common.data.notification.rule.trigger.PlainTextCredentialsTrigger;
import org.thingsboard.server.common.data.notification.rule.trigger.config.NotificationRuleTriggerType;
import org.thingsboard.server.common.data.notification.rule.trigger.config.PlainTextCredentialsNotificationRuleTriggerConfig;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;
import org.thingsboard.server.dao.tenant.TenantService;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class PlainTextCredentialsTriggerProcessor implements NotificationRuleTriggerProcessor<PlainTextCredentialsTrigger, PlainTextCredentialsNotificationRuleTriggerConfig> {

    static final String SYSTEM_TENANT_NAME = "System";

    private final TenantService tenantService;

    @Override
    public boolean matchesFilter(PlainTextCredentialsTrigger trigger, PlainTextCredentialsNotificationRuleTriggerConfig triggerConfig) {
        return trigger.getCount() > 0;
    }

    @Override
    public RuleOriginatedNotificationInfo constructNotificationInfo(PlainTextCredentialsTrigger trigger) {
        String tenantName = trigger.getTenantId().isSysTenantId() ? SYSTEM_TENANT_NAME :
                Optional.ofNullable(tenantService.findTenantById(trigger.getTenantId())).map(Tenant::getName).orElse(null);
        return PlainTextCredentialsNotificationInfo.builder()
                .tenantId(trigger.getTenantId())
                .tenantName(tenantName)
                .count(trigger.getCount())
                .findings(formatFindings(trigger.getFindings(), trigger.getCount()))
                .build();
    }

    static String formatFindings(List<PlainTextCredentialFinding> findings, int count) {
        List<PlainTextCredentialFinding> shown = findings != null ? findings : List.of();
        String text = shown.stream().map(PlainTextCredentialFinding::toShortString).collect(Collectors.joining(", "));
        int more = count - shown.size();
        if (more > 0) {
            text = text.isEmpty() ? count + " fields" : text + " and " + more + " more";
        }
        return text;
    }

    @Override
    public NotificationRuleTriggerType getTriggerType() {
        return NotificationRuleTriggerType.PLAIN_TEXT_CREDENTIALS;
    }

}
