// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.auth.jwt;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;
import org.thingsboard.server.service.security.auth.extractor.TokenExtractor;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.system.SysAdminIpAccessService;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

public class JwtTokenAuthenticationProcessingFilterTest {

    private final JwtTokenAuthenticationProcessingFilter filter = new JwtTokenAuthenticationProcessingFilter(
            mock(AuthenticationFailureHandler.class), mock(TokenExtractor.class), AnyRequestMatcher.INSTANCE,
            new SysAdminIpAccessService(mock(IpAllowlistSettingsService.class), "", "10.0.0.0/24"));

    @AfterEach
    public void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    public void sysAdminClientAddress_isResolvedThroughTrustedProxy() throws Exception {
        assertThat(clientAddressAfterAuthentication(Authority.SYS_ADMIN)).isEqualTo("198.51.100.7");
    }

    @Test
    public void otherUsersClientAddress_isTheRequestAddress() throws Exception {
        assertThat(clientAddressAfterAuthentication(Authority.TENANT_ADMIN)).isEqualTo("10.0.0.7");
    }

    private String clientAddressAfterAuthentication(Authority authority) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setRemoteAddr("10.0.0.7");
        request.addHeader("X-Forwarded-For", "198.51.100.7");
        SecurityUser user = new SecurityUser();
        user.setAuthority(authority);
        filter.successfulAuthentication(request, new MockHttpServletResponse(), mock(FilterChain.class),
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
        return user.getClientAddress();
    }

}
