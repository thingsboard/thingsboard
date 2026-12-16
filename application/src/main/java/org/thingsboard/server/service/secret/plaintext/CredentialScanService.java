// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.secret.plaintext;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.notification.rule.trigger.PlainTextCredentialsTrigger;
import org.thingsboard.server.common.data.page.PageDataIterable;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;
import org.thingsboard.server.common.msg.notification.NotificationRuleProcessor;
import org.thingsboard.server.common.msg.queue.ServiceType;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.queue.discovery.PartitionService;
import org.thingsboard.server.queue.util.TbCoreComponent;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;

/**
 * Scheduled check for credentials saved as plain text.
 * <p>
 * Every {@code tick_ms} the node that owns the system tenant partition takes a Postgres advisory lock (so two nodes
 * never run it at the same time during rebalancing) and runs the check when the last run, stored in the system
 * admin settings ({@value #STATE_SETTINGS_KEY}), is at least {@code interval_ms} old. Restarts therefore never
 * postpone the check by more than one tick.
 * <p>
 * Tenants (and the system) without an enabled "Plain-text credentials" notification rule are not checked.
 */
@Slf4j
@TbCoreComponent
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "security.plain_text_credentials_check", name = "enabled", havingValue = "true")
public class CredentialScanService {

    public static final String STATE_SETTINGS_KEY = "plainTextCredentialsCheck";
    // arbitrary constant, unique among the advisory locks of ThingsBoard
    static final long ADVISORY_LOCK_KEY = 0x7462_7074_6372_6564L;

    private final PlainTextCredentialsService plainTextCredentialsService;
    private final NotificationRuleProcessor notificationRuleProcessor;
    private final TenantService tenantService;
    private final PartitionService partitionService;
    private final AdminSettingsService adminSettingsService;
    private final DataSource dataSource;

    @Value("${security.plain_text_credentials_check.interval_ms:86400000}")
    private long intervalMs;
    @Value("${security.plain_text_credentials_check.batch_count:100}")
    private int batchCount;
    @Value("${security.plain_text_credentials_check.pause_ms:100}")
    private long pauseMs;
    @Value("${security.plain_text_credentials_check.notification.max_rows:10}")
    private int maxRows;

    @Scheduled(initialDelayString = "#{T(org.apache.commons.lang3.RandomUtils).nextLong(0, ${security.plain_text_credentials_check.tick_ms:3600000}L)}",
            fixedDelayString = "${security.plain_text_credentials_check.tick_ms:3600000}")
    public void scheduledCheck() {
        if (!partitionService.isSystemTenantPartitionMine(ServiceType.TB_CORE)) {
            return;
        }
        try (Connection lockConnection = dataSource.getConnection()) {
            lockConnection.setAutoCommit(true); // session-level lock, no open transaction while the check runs
            if (!tryLock(lockConnection)) {
                log.debug("Plain-text credentials check is already running on another node");
                return;
            }
            try {
                long now = System.currentTimeMillis();
                if (now - getLastRunTs() >= intervalMs) {
                    checkAll();
                    saveLastRunTs(now);
                }
            } finally {
                unlock(lockConnection);
            }
        } catch (Exception e) {
            log.warn("Plain-text credentials check failed", e);
        }
    }

    void checkAll() throws InterruptedException {
        long startTs = System.currentTimeMillis();
        int checked = 0;
        for (TenantId tenantId : new PageDataIterable<>(tenantService::findTenantsIds, batchCount)) {
            if (checkTenant(tenantId)) {
                checked++;
                if (pauseMs > 0) {
                    Thread.sleep(pauseMs);
                }
            }
        }
        if (checkTenant(TenantId.SYS_TENANT_ID)) {
            checked++;
        }
        log.info("Plain-text credentials check finished for {} tenant(s) in {} ms", checked, System.currentTimeMillis() - startTs);
    }

    /** @return true when the tenant has an enabled rule and was checked */
    public boolean checkTenant(TenantId tenantId) {
        if (!plainTextCredentialsService.isRuleEnabledInDb(tenantId)) {
            return false;
        }
        try {
            List<PlainTextCredentialFinding> findings = plainTextCredentialsService.check(tenantId);
            log.debug("[{}] Plain-text credentials check: {} finding(s)", tenantId, findings.size());
            if (!findings.isEmpty()) {
                notificationRuleProcessor.process(PlainTextCredentialsTrigger.builder()
                        .tenantId(tenantId)
                        .count(findings.size())
                        .findings(List.copyOf(findings.subList(0, Math.min(Math.max(maxRows, 0), findings.size()))))
                        .build());
            }
        } catch (Exception e) {
            log.warn("[{}] Plain-text credentials check failed: {}", tenantId, e.getMessage());
        }
        return true;
    }

    long getLastRunTs() {
        AdminSettings state = adminSettingsService.findAdminSettingsByTenantIdAndKey(TenantId.SYS_TENANT_ID, STATE_SETTINGS_KEY);
        return state != null && state.getJsonValue() != null ? state.getJsonValue().path("lastRunTs").asLong(0) : 0;
    }

    void saveLastRunTs(long ts) {
        AdminSettings state = adminSettingsService.findAdminSettingsByTenantIdAndKey(TenantId.SYS_TENANT_ID, STATE_SETTINGS_KEY);
        if (state == null) {
            state = new AdminSettings();
            state.setTenantId(TenantId.SYS_TENANT_ID);
            state.setKey(STATE_SETTINGS_KEY);
        }
        state.setJsonValue(JacksonUtil.newObjectNode().put("lastRunTs", ts));
        adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, state);
    }

    private static boolean tryLock(Connection connection) throws Exception {
        try (PreparedStatement ps = connection.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            ps.setLong(1, ADVISORY_LOCK_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getBoolean(1);
            }
        }
    }

    /**
     * Releases the session-level lock. If the release is not confirmed, the connection is closed for good instead of
     * going back to the pool: ending the database session releases the lock, so it can never stay held.
     */
    private static void unlock(Connection connection) {
        boolean released = false;
        try (PreparedStatement ps = connection.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            ps.setLong(1, ADVISORY_LOCK_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                released = rs.next() && rs.getBoolean(1);
            }
        } catch (Exception e) {
            log.warn("Failed to release the plain-text credentials check lock", e);
        }
        if (!released) {
            log.warn("Plain-text credentials check lock was not released, closing the database connection");
            try {
                connection.abort(Runnable::run);
            } catch (Exception e) {
                log.warn("Failed to close the database connection", e);
            }
        }
    }

}
