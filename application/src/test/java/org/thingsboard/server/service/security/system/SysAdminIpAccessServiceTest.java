// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.system;

import org.junit.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;
import org.thingsboard.server.service.security.exception.IpNotAllowedException;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.system.SysAdminIpAccessService.Denial;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SysAdminIpAccessServiceTest {

    private static final SecurityUser SYS_ADMIN = user(Authority.SYS_ADMIN);

    private final IpAllowlistSettingsService settingsService = mock(IpAllowlistSettingsService.class);
    private final SysAdminIpAccessService service = new SysAdminIpAccessService(settingsService, "", "10.0.0.0/24");

    @Test
    public void trustedProxyCidr_isFollowed() {
        assertThat(service.resolveClientIp(new RequestSource("10.0.0.7", List.of("198.51.100.7"), true))).isEqualTo("198.51.100.7");
        assertThat(service.resolveClientIp(new RequestSource("10.0.1.7", List.of("198.51.100.7"), true))).isEqualTo("10.0.1.7");
    }

    @Test
    public void behindUntrustedProxy_onlyWhenAnUntrustedPeerForwarded() {
        assertThat(service.isBehindUntrustedProxy(new RequestSource("203.0.113.1", List.of("198.51.100.7"), true))).isTrue();
        assertThat(service.isBehindUntrustedProxy(new RequestSource("10.0.0.7", List.of("198.51.100.7"), true))).isFalse();
        assertThat(service.isBehindUntrustedProxy(new RequestSource("203.0.113.1", List.of(), false))).isFalse();
    }

    @Test
    public void clientAddress_ofSysAdmin_fallsBackToThePeerNotTheForwardedHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.7");
        request.addHeader("Forwarded", "proto=https");
        assertThat(service.clientAddress(user(Authority.SYS_ADMIN), request)).isEqualTo("10.0.0.7");
    }

    @Test
    public void compiledListFollowsSettingsChanges() {
        RequestSource client = new RequestSource("198.51.100.7", List.of(), false);
        givenAllowlist("198.51.100.0/24");
        assertThatCode(() -> service.checkAccess(SYS_ADMIN, client, Denial.EXPLAINED)).doesNotThrowAnyException();

        givenAllowlist("203.0.113.0/24");
        assertThatThrownBy(() -> service.checkAccess(SYS_ADMIN, client, Denial.EXPLAINED)).isInstanceOf(IpNotAllowedException.class);
    }

    @Test
    public void invalidStoredList_deniesOthers_butKeepsLoopbackAndProvisioned() {
        SysAdminIpAccessService withProvisioned = new SysAdminIpAccessService(settingsService, "192.0.2.99", "");
        givenAllowlist("not-an-ip");
        assertThatThrownBy(() -> withProvisioned.checkAccess(SYS_ADMIN, new RequestSource("198.51.100.7", List.of(), false), Denial.EXPLAINED))
                .isInstanceOf(IpNotAllowedException.class);
        assertThatCode(() -> withProvisioned.checkAccess(SYS_ADMIN, new RequestSource("127.0.0.1", List.of(), false), Denial.EXPLAINED))
                .doesNotThrowAnyException();
        assertThatCode(() -> withProvisioned.checkAccess(SYS_ADMIN, new RequestSource("192.0.2.99", List.of(), false), Denial.EXPLAINED))
                .doesNotThrowAnyException();
    }

    @Test
    public void passwordLogin_concealsTheReason_tokenAccessRevealsIt() {
        givenAllowlist("203.0.113.0/24");
        RequestSource blocked = new RequestSource("198.51.100.7", List.of(), false);
        assertThatThrownBy(() -> service.checkAccess(SYS_ADMIN, blocked, Denial.AS_BAD_CREDENTIALS))
                .isInstanceOfSatisfying(IpNotAllowedException.class, e -> assertThat(e.isRevealReason()).isFalse());
        assertThatThrownBy(() -> service.checkAccess(SYS_ADMIN, blocked, Denial.EXPLAINED))
                .isInstanceOfSatisfying(IpNotAllowedException.class, e -> assertThat(e.isRevealReason()).isTrue());
    }

    @Test
    public void otherAuthorities_areNeverChecked() {
        givenAllowlist("203.0.113.0/24");
        assertThatCode(() -> service.checkAccess(user(Authority.TENANT_ADMIN), null, Denial.EXPLAINED)).doesNotThrowAnyException();
    }

    @Test
    public void clientAddress_ofOtherUsers_isTheRequestAddress() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("203.0.113.1");
        request.addHeader("X-Forwarded-For", "198.51.100.7");
        assertThat(service.clientAddress(user(Authority.TENANT_ADMIN), request)).isEqualTo("203.0.113.1");
    }

    @Test
    public void clientAddress_ofSysAdmin_isResolvedThroughTrustedProxy() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.7");
        request.addHeader("X-Forwarded-For", "198.51.100.7");
        assertThat(service.clientAddress(user(Authority.SYS_ADMIN), request)).isEqualTo("198.51.100.7");
    }

    private void givenAllowlist(String... entries) {
        IpAllowlistSettings settings = new IpAllowlistSettings();
        settings.setIpAllowlist(List.of(entries));
        when(settingsService.getIpAllowlistSettings()).thenReturn(settings);
    }

    private static SecurityUser user(Authority authority) {
        SecurityUser user = mock(SecurityUser.class);
        when(user.getAuthority()).thenReturn(authority);
        when(user.getEmail()).thenReturn("admin@example.com");
        return user;
    }

}
