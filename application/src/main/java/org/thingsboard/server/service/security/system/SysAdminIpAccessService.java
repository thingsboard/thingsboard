// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.util.matcher.IpAddressMatcher;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.exception.IpNotAllowedException;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.util.Arrays;
import java.util.List;

@Service
@TbCoreComponent
public class SysAdminIpAccessService {

    private final IpAllowlistSettingsService ipAllowlistSettingsService;
    private final List<String> provisionedIpAllowlist;
    private final List<IpAddressMatcher> provisionedMatchers;
    private final List<IpAddressMatcher> trustedProxyMatchers;
    private volatile CompiledAllowlist ipAllowlist = new CompiledAllowlist(List.of(), List.of());

    public SysAdminIpAccessService(IpAllowlistSettingsService ipAllowlistSettingsService,
                                   ProvisionedIpAllowlist provisionedIpAllowlist,
                                   @Value("${security.sysadmin_ip_allowlist.trusted_proxies:}") String trustedProxies) {
        this.ipAllowlistSettingsService = ipAllowlistSettingsService;
        this.provisionedIpAllowlist = provisionedIpAllowlist.get();
        this.provisionedMatchers = IpAllowlistUtils.compile(this.provisionedIpAllowlist);
        List<String> trusted = Arrays.stream(trustedProxies.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        IpAllowlistUtils.validate(trusted);
        this.trustedProxyMatchers = IpAllowlistUtils.compile(trusted);
    }

    public void checkAccess(Authentication authentication, HttpServletRequest request) {
        if (authentication.getPrincipal() instanceof SecurityUser user && user.getAuthority() == Authority.SYS_ADMIN) {
            checkAccess(user.getAuthority(), RequestSource.of(request));
        }
    }

    public void checkAccess(Authority authority, RequestSource source) {
        if (authority != Authority.SYS_ADMIN) {
            return;
        }
        List<IpAddressMatcher> matchers = getIpAllowlistMatchers();
        if (matchers.isEmpty() && provisionedMatchers.isEmpty()) {
            return;
        }
        String clientIp = source != null ? resolveClientIp(source) : null;
        if (!IpAllowlistUtils.isAllowed(matchers, provisionedMatchers, clientIp)) {
            throw new IpNotAllowedException("Access for system administrators is not allowed from IP address " + clientIp);
        }
    }

    public String resolveClientIp(RequestSource source) {
        return IpAllowlistUtils.resolveClientIp(source, this::isTrustedProxy);
    }

    public void validateIpAllowlist(List<String> newIpAllowlist, RequestSource caller, boolean force) throws ThingsboardException {
        try {
            IpAllowlistUtils.validate(newIpAllowlist);
        } catch (IllegalArgumentException e) {
            throw new ThingsboardException(e.getMessage(), ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        if (force) {
            return;
        }
        String callerIp = resolveClientIp(caller);
        if (!IpAllowlistUtils.isAllowed(IpAllowlistUtils.compile(newIpAllowlist), provisionedMatchers, callerIp)) {
            throw new ThingsboardException("Saving this list would lock out your own current IP (" + (callerIp != null ? callerIp : "unknown") + ").",
                    ThingsboardErrorCode.IP_ALLOWLIST_LOCKOUT);
        }
    }

    public List<String> getProvisionedIpAllowlist() {
        return provisionedIpAllowlist;
    }

    private List<IpAddressMatcher> getIpAllowlistMatchers() {
        List<String> current = ipAllowlistSettingsService.getIpAllowlistSettings().getIpAllowlist();
        List<String> source = current != null ? current : List.of();
        CompiledAllowlist compiled = ipAllowlist;
        if (!compiled.source().equals(source)) {
            compiled = new CompiledAllowlist(List.copyOf(source), IpAllowlistUtils.compile(source));
            ipAllowlist = compiled;
        }
        return compiled.matchers();
    }

    // loopback is the server itself, e.g. a local reverse proxy or ThingsBoard's own AI requests
    private boolean isTrustedProxy(String address) {
        return IpAllowlistUtils.isLoopback(address) || IpAllowlistUtils.matchesAny(trustedProxyMatchers, address);
    }

    private record CompiledAllowlist(List<String> source, List<IpAddressMatcher> matchers) {}

}
