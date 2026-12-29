// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;
import org.thingsboard.server.queue.util.TbCoreComponent;

import java.util.List;

// reports deployments where the SYS_ADMIN IP allowlist can be bypassed
@Slf4j
@Component
@TbCoreComponent
public class SysAdminIpAllowlistEnvironmentCheck {

    private final IpAllowlistSettingsService ipAllowlistSettingsService;
    private final String provisioned;
    private final String forwardHeadersStrategy;
    private final boolean ssrfProtectionEnabled;

    public SysAdminIpAllowlistEnvironmentCheck(IpAllowlistSettingsService ipAllowlistSettingsService,
                                               @Value("${security.sysadmin_ip_allowlist.provisioned:}") String provisioned,
                                               @Value("${server.forward_headers_strategy:framework}") String forwardHeadersStrategy,
                                               @Value("${actors.rule.external.ssrf_protection_enabled:false}") boolean ssrfProtectionEnabled) {
        this.ipAllowlistSettingsService = ipAllowlistSettingsService;
        this.provisioned = provisioned;
        this.forwardHeadersStrategy = forwardHeadersStrategy;
        this.ssrfProtectionEnabled = ssrfProtectionEnabled;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void check() {
        if (isNativeStrategy(forwardHeadersStrategy)) {
            // the container rewrites the remote address from X-Forwarded-For sent by any private-network client
            log.error("HTTP_FORWARD_HEADERS_STRATEGY=native is not supported with the SYS_ADMIN IP allowlist: a client on a private network "
                    + "can spoof its IP. Use 'framework' or 'none' and list reverse proxies in SECURITY_SYSADMIN_IP_ALLOWLIST_TRUSTED_PROXIES");
        }
        if (!ssrfProtectionEnabled && isAllowlistConfigured()) {
            // loopback is always allowed, and a REST API Call rule node can reach it
            log.warn("The SYS_ADMIN IP allowlist is configured while SSRF_PROTECTION_ENABLED=false: a tenant administrator can reach "
                    + "this node over loopback through a REST API Call rule node, which the allowlist always admits. Enable SSRF protection");
        }
    }

    static boolean isNativeStrategy(String forwardHeadersStrategy) {
        return forwardHeadersStrategy != null && "native".equalsIgnoreCase(forwardHeadersStrategy.trim());
    }

    private boolean isAllowlistConfigured() {
        if (!provisioned.isBlank()) {
            return true;
        }
        try {
            List<String> stored = ipAllowlistSettingsService.getIpAllowlistSettings().getIpAllowlist();
            return stored != null && !stored.isEmpty();
        } catch (Exception e) {
            // a diagnostic must not fail the startup
            log.warn("Could not read the SYS_ADMIN IP allowlist to check the environment", e);
            return false;
        }
    }

}
