// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.thingsboard.server.common.data.id.NotificationTargetId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.notification.NotificationType;
import org.thingsboard.server.common.data.notification.targets.NotificationTarget;
import org.thingsboard.server.common.data.notification.targets.platform.PlatformUsersNotificationTargetConfig;
import org.thingsboard.server.common.data.notification.targets.platform.SystemAdministratorsFilter;
import org.thingsboard.server.common.data.notification.targets.platform.TenantAdministratorsFilter;
import org.thingsboard.server.common.data.notification.targets.platform.UsersFilterType;
import org.thingsboard.server.common.data.page.KeysetIterable;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.dao.notification.DefaultNotifications;
import org.thingsboard.server.dao.notification.DefaultNotifications.DefaultNotification;
import org.thingsboard.server.dao.notification.DefaultNotifications.DefaultRule;
import org.thingsboard.server.dao.notification.NotificationSettingsService;
import org.thingsboard.server.dao.notification.NotificationRuleService;
import org.thingsboard.server.dao.notification.NotificationTargetService;
import org.thingsboard.server.dao.notification.NotificationTemplateService;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.queue.util.TbCoreComponent;

import java.util.List;
import java.util.function.Predicate;

/**
 * Creates the default "Plain-text credentials" notification template and rule for the system administrator
 * and for every existing tenant, with the "System administrators" / "Tenant administrators" target as recipients
 * (created if missing). A tenant that already has a template of this type is skipped, so the migration
 * can be re-run and never brings back a rule that was deleted.
 */
@Slf4j
@Component
@TbCoreComponent
@RequiredArgsConstructor
public class V4_4_2_1Migration implements Migration {

    private static final int TENANTS_PAGE_SIZE = 256;
    private static final int NAME_SEARCH_LIMIT = 100;

    private final NotificationSettingsService notificationSettingsService;
    private final NotificationTargetService notificationTargetService;
    private final DefaultNotifications defaultNotifications;
    private final TenantService tenantService;
    private final NotificationTemplateService notificationTemplateService;
    private final NotificationRuleService notificationRuleService;
    private final PlatformTransactionManager transactionManager;

    @Override
    public String getVersion() {
        return "4.4.2.1";
    }

    @Override
    public void apply() {
        createIfMissing(TenantId.SYS_TENANT_ID, DefaultNotifications.plainTextCredentialsForSysadmin, UsersFilterType.SYSTEM_ADMINISTRATORS);
    }

    @Override
    public void applyAfterCommit() {
        int created = 0;
        int failed = 0;
        for (TenantId tenantId : new KeysetIterable<>(tenantService::findTenantIdsAfter, TENANTS_PAGE_SIZE)) {
            // one tenant must not stop the others, nor block the upgrade on every start
            try {
                if (createIfMissing(tenantId, DefaultNotifications.plainTextCredentials, UsersFilterType.TENANT_ADMINISTRATORS)) {
                    created++;
                }
            } catch (Exception e) {
                failed++;
                log.warn("[{}] Failed to create the plain-text credentials notification", tenantId, e);
            }
        }
        log.info("Created the plain-text credentials notification for {} tenant(s), failed for {}", created, failed);
    }

    private boolean createIfMissing(TenantId tenantId, DefaultNotification notification, UsersFilterType recipients) {
        if (notificationSettingsService.isNotificationConfigured(tenantId, NotificationType.PLAIN_TEXT_CREDENTIALS)) {
            return false;
        }
        DefaultNotification toCreate = withFreeNames(tenantId, notification);
        // one transaction: a template saved without its rule would count as configured and never get the rule
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            NotificationTargetId targetId = notificationTargetService.findNotificationTargetsByTenantIdAndUsersFilterType(tenantId, recipients).stream()
                    .findFirst()
                    .map(NotificationTarget::getId)
                    .orElseGet(() -> createTarget(tenantId, recipients).getId());
            defaultNotifications.create(tenantId, toCreate, targetId);
        });
        return true;
    }

    /**
     * Same target as a new tenant (or a new install) gets. Created when an admin deleted it, so the rule always
     * has recipients and the tenant is checked.
     */
    private NotificationTarget createTarget(TenantId tenantId, UsersFilterType recipients) {
        boolean sysadmins = recipients == UsersFilterType.SYSTEM_ADMINISTRATORS;
        String baseName = sysadmins ? DefaultNotifications.SYSTEM_ADMINISTRATORS_TARGET_NAME : DefaultNotifications.TENANT_ADMINISTRATORS_TARGET_NAME;
        PlatformUsersNotificationTargetConfig config = new PlatformUsersNotificationTargetConfig();
        config.setUsersFilter(sysadmins ? new SystemAdministratorsFilter() : new TenantAdministratorsFilter());
        config.setDescription(sysadmins ? DefaultNotifications.SYSTEM_ADMINISTRATORS_TARGET_DESCRIPTION : DefaultNotifications.TENANT_ADMINISTRATORS_TARGET_DESCRIPTION);
        NotificationTarget target = new NotificationTarget();
        target.setTenantId(tenantId);
        target.setName(freeName(baseName, name -> notificationTargetService
                .findNotificationTargetsByTenantId(tenantId, new PageLink(NAME_SEARCH_LIMIT, 0, name))
                .getData().stream().anyMatch(existing -> name.equals(existing.getName()))));
        target.setConfiguration(config);
        log.info("[{}] Created the missing '{}' notification target for the plain-text credentials rule", tenantId, target.getName());
        return notificationTargetService.saveNotificationTarget(tenantId, target);
    }

    /**
     * Template and rule names are unique per tenant. A tenant may already use the default names for its own
     * template or rule: then " (2)", " (3)", ... is added instead of failing.
     */
    private DefaultNotification withFreeNames(TenantId tenantId, DefaultNotification notification) {
        String templateName = freeName(notification.getName(), name -> notificationTemplateService
                .findNotificationTemplatesByTenantIdAndNotificationTypes(tenantId, List.of(NotificationType.values()), new PageLink(NAME_SEARCH_LIMIT, 0, name))
                .getData().stream().anyMatch(template -> name.equals(template.getName())));
        DefaultRule rule = notification.getRule();
        if (rule != null) {
            String ruleName = freeName(rule.getName(), name -> notificationRuleService
                    .findNotificationRulesByTenantId(tenantId, new PageLink(NAME_SEARCH_LIMIT, 0, name))
                    .getData().stream().anyMatch(existing -> name.equals(existing.getName())));
            rule = rule.toBuilder().name(ruleName).build();
        }
        return notification.toBuilder().name(templateName).rule(rule).build();
    }

    private static String freeName(String name, Predicate<String> taken) {
        String candidate = name;
        for (int i = 2; taken.test(candidate); i++) {
            candidate = name + " (" + i + ")";
        }
        return candidate;
    }

}
