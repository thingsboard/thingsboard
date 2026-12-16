// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.exception.IpNotAllowedException;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.util.List;

@Slf4j
@Service
@TbCoreComponent
public class SysAdminIpAccessService {

    private final IpAllowlistSettingsService ipAllowlistSettingsService;
    private final IpAllowlist provisioned;
    private final IpAllowlist trustedProxies;
    // the settings cache may be Redis and holds plain data, so the compiled form is kept here
    private volatile IpAllowlist ipAllowlist = IpAllowlist.EMPTY;

    public SysAdminIpAccessService(IpAllowlistSettingsService ipAllowlistSettingsService,
                                   @Value("${security.sysadmin_ip_allowlist.provisioned:}") String provisioned,
                                   @Value("${security.sysadmin_ip_allowlist.trusted_proxies:}") String trustedProxies) {
        this.ipAllowlistSettingsService = ipAllowlistSettingsService;
        this.provisioned = IpAllowlist.parse(provisioned);
        this.trustedProxies = IpAllowlist.parse(trustedProxies);
    }

    public enum Denial {
        // for a caller who already proved who they are (token, API key, OAuth2)
        EXPLAINED,
        // answers like a wrong password, so a login attempt can't tell which emails are system administrators
        AS_BAD_CREDENTIALS
    }

    public void checkAccess(Authentication authentication, HttpServletRequest request) {
        if (authentication.getPrincipal() instanceof SecurityUser user && user.getAuthority() == Authority.SYS_ADMIN) {
            checkAccess(user, RequestSource.of(request), Denial.EXPLAINED);
        }
    }

    // a null source is an unknown client, denied whenever access is restricted
    public void checkAccess(User user, RequestSource source, Denial denial) {
        if (user.getAuthority() != Authority.SYS_ADMIN) {
            return;
        }
        IpAllowlist current = currentIpAllowlist();
        if (current.isEmpty() && provisioned.isEmpty()) {
            return;
        }
        String clientIp = source != null ? resolveClientIp(source) : null;
        if (!IpAllowlistUtils.isAllowed(current, provisioned, clientIp)) {
            log.warn("Denied SYS_ADMIN access for {} from {}: the IP is not in the allowlist", user.getEmail(), describeClient(source, clientIp));
            throw new IpNotAllowedException(denial == Denial.EXPLAINED);
        }
    }

    private static String describeClient(RequestSource source, String clientIp) {
        if (clientIp != null) {
            return clientIp;
        }
        return source == null ? "an unknown client (the request carried no source address)"
                : "an unknown client IP (a trusted proxy forwarded no usable client address, or sent both X-Forwarded-For and Forwarded)";
    }

    // the address the allowlist judges for system administrators; other users keep the forwarded-header address
    public String clientAddress(SecurityUser user, HttpServletRequest request) {
        if (user.getAuthority() != Authority.SYS_ADMIN) {
            return request.getRemoteAddr();
        }
        RequestSource source = RequestSource.of(request);
        String resolved = resolveClientIp(source);
        return resolved != null ? resolved : source.peerAddress();
    }

    public String resolveClientIp(RequestSource source) {
        return IpAllowlistUtils.resolveClientIp(source, this::isTrustedProxy);
    }

    public boolean isBehindUntrustedProxy(RequestSource source) {
        return source.forwarded() && !isTrustedProxy(source.peerAddress());
    }

    public List<String> getProvisionedIpAllowlist() {
        return provisioned.entries();
    }

    // whether a candidate list, together with loopback and the provisioned list, would admit this client
    boolean admits(IpAllowlist candidate, String clientIp) {
        return IpAllowlistUtils.isAllowed(candidate, provisioned, clientIp);
    }

    private IpAllowlist currentIpAllowlist() {
        List<String> entries = ipAllowlistSettingsService.getIpAllowlistSettings().getIpAllowlist();
        List<String> source = entries != null ? entries : List.of();
        IpAllowlist compiled = ipAllowlist;
        if (!compiled.entries().equals(source)) {
            try {
                compiled = IpAllowlist.of(source);
            } catch (IllegalArgumentException e) {
                // loopback and the provisioned list still work, so the list can be fixed without touching the database
                log.error("The stored SYS_ADMIN IP allowlist is invalid, only loopback and the provisioned list are allowed until it is fixed", e);
                compiled = IpAllowlist.denyAll(source);
            }
            ipAllowlist = compiled;
        }
        return compiled;
    }

    // loopback is the server itself, e.g. a local reverse proxy or ThingsBoard's own AI requests
    private boolean isTrustedProxy(String address) {
        return IpAllowlistUtils.isLoopback(address) || trustedProxies.matches(address);
    }

}
