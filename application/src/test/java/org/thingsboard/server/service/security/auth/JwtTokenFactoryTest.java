// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.security.auth;

import io.jsonwebtoken.Claims;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.Before;
import org.junit.Test;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.model.JwtPair;
import org.thingsboard.server.common.data.security.model.JwtSettings;
import org.thingsboard.server.common.data.security.model.JwtToken;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.service.security.auth.jwt.settings.DefaultJwtSettingsService;
import org.thingsboard.server.service.security.auth.jwt.settings.DefaultJwtSettingsValidator;
import org.thingsboard.server.service.security.auth.jwt.settings.JwtSettingsService;
import org.thingsboard.server.service.security.auth.legal.LegalAcceptanceGate;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.model.token.AccessJwtToken;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;
import org.thingsboard.server.service.security.permission.UserPermissionsService;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Calendar;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class JwtTokenFactoryTest {

    private JwtTokenFactory tokenFactory;
    private AdminSettingsService adminSettingsService;
    private JwtSettingsService jwtSettingsService;
    private LegalAcceptanceGate legalAcceptanceGate;
    private UserPermissionsService userPermissionsService;

    private JwtSettings jwtSettings;

    @Before
    public void beforeEach() {
        jwtSettings = new JwtSettings();
        jwtSettings.setTokenIssuer("tb");
        jwtSettings.setTokenSigningKey(Base64.getEncoder().encodeToString(RandomStringUtils.secure().nextAlphanumeric(64).getBytes(StandardCharsets.UTF_8)));
        jwtSettings.setTokenExpirationTime((int) TimeUnit.HOURS.toSeconds(2));
        jwtSettings.setRefreshTokenExpTime((int) TimeUnit.DAYS.toSeconds(7));

        adminSettingsService = mock(AdminSettingsService.class);
        jwtSettingsService = mockJwtSettingsService();
        mockJwtSettings(jwtSettings);

        legalAcceptanceGate = mock(LegalAcceptanceGate.class);
        userPermissionsService = mock(UserPermissionsService.class);
        tokenFactory = new JwtTokenFactory(jwtSettingsService, userPermissionsService, legalAcceptanceGate);
    }

    @Test
    public void testCreateAndParseAccessJwtToken() {
        SecurityUser securityUser = createSecurityUser();

        testCreateAndParseAccessJwtToken(securityUser);

        securityUser = new SecurityUser(securityUser, true, new UserPrincipal(UserPrincipal.Type.PUBLIC_ID, securityUser.getEmail()), null);
        securityUser.setFirstName(null);
        securityUser.setLastName(null);
        securityUser.setCustomerId(null);

        testCreateAndParseAccessJwtToken(securityUser);
    }

    public void testCreateAndParseAccessJwtToken(SecurityUser securityUser) {
        AccessJwtToken accessToken = tokenFactory.createAccessJwtToken(securityUser);
        checkExpirationTime(accessToken, jwtSettings.getTokenExpirationTime());

        SecurityUser parsedSecurityUser = tokenFactory.parseAccessJwtToken(accessToken.token());
        assertThat(parsedSecurityUser.getId()).isEqualTo(securityUser.getId());
        assertThat(parsedSecurityUser.getEmail()).isEqualTo(securityUser.getEmail());
        assertThat(parsedSecurityUser.getUserPrincipal()).matches(userPrincipal -> {
            return userPrincipal.getType().equals(securityUser.getUserPrincipal().getType())
                    && userPrincipal.getValue().equals(securityUser.getUserPrincipal().getValue());
        });
        assertThat(parsedSecurityUser.getAuthorities()).isEqualTo(securityUser.getAuthorities());
        assertThat(parsedSecurityUser.isEnabled()).isEqualTo(securityUser.isEnabled());
        assertThat(parsedSecurityUser.getTenantId()).isEqualTo(securityUser.getTenantId());
        assertThat(parsedSecurityUser.getCustomerId()).isEqualTo(securityUser.getCustomerId());
        assertThat(parsedSecurityUser.getFirstName()).isEqualTo(securityUser.getFirstName());
        assertThat(parsedSecurityUser.getLastName()).isEqualTo(securityUser.getLastName());
        assertThat(parsedSecurityUser.getSessionId()).isNotNull().isEqualTo(securityUser.getSessionId());
    }

    @Test
    public void testCreateAndParseRefreshJwtToken() {
        SecurityUser securityUser = createSecurityUser();

        JwtToken refreshToken = tokenFactory.createRefreshToken(securityUser);
        checkExpirationTime(refreshToken, jwtSettings.getRefreshTokenExpTime());

        SecurityUser parsedSecurityUser = tokenFactory.parseRefreshToken(refreshToken.token());
        assertThat(parsedSecurityUser.getId()).isEqualTo(securityUser.getId());
        assertThat(parsedSecurityUser.getUserPrincipal()).matches(userPrincipal -> {
            return userPrincipal.getType().equals(securityUser.getUserPrincipal().getType())
                    && userPrincipal.getValue().equals(securityUser.getUserPrincipal().getValue());
        });
        assertThat(parsedSecurityUser.getAuthority()).isNull();
    }

    @Test
    public void testCreateAndParsePreVerificationJwtToken() {
        SecurityUser securityUser = createSecurityUser();
        int tokenLifetime = (int) TimeUnit.MINUTES.toSeconds(30);
        JwtToken preVerificationToken = tokenFactory.createScopedToken(securityUser, Authority.PRE_VERIFICATION_TOKEN, tokenLifetime);
        checkExpirationTime(preVerificationToken, tokenLifetime);

        SecurityUser parsedSecurityUser = tokenFactory.parseAccessJwtToken(preVerificationToken.token());
        assertThat(parsedSecurityUser.getId()).isEqualTo(securityUser.getId());
        assertThat(parsedSecurityUser.getAuthority()).isEqualTo(Authority.PRE_VERIFICATION_TOKEN);
        assertThat(parsedSecurityUser.getTenantId()).isEqualTo(securityUser.getTenantId());
        assertThat(parsedSecurityUser.getCustomerId()).isEqualTo(securityUser.getCustomerId());
        assertThat(parsedSecurityUser.getUserPrincipal()).matches(userPrincipal -> {
            return userPrincipal.getType() == UserPrincipal.Type.USER_NAME
                    && userPrincipal.getValue().equals(securityUser.getUserPrincipal().getValue());
        });
    }

    @Test
    public void testGetExpirationTimeFromClaims() {
        SecurityUser securityUser = createSecurityUser();

        AccessJwtToken accessToken = tokenFactory.createAccessJwtToken(securityUser);

        Claims claims = accessToken.getClaims();
        assertThat(claims.getExpiration()).matches(actualExpirationTime -> {
            Calendar expirationTime = Calendar.getInstance();
            expirationTime.setTime(new Date());
            expirationTime.add(Calendar.SECOND, jwtSettings.getTokenExpirationTime());
            if (actualExpirationTime.equals(expirationTime.getTime())) {
                return true;
            } else if (actualExpirationTime.before(expirationTime.getTime())) {
                int gap = 2;
                expirationTime.add(Calendar.SECOND, -gap);
                return actualExpirationTime.after(expirationTime.getTime());
            } else {
                return false;
            }
        });
    }

    @Test
    public void testSessionId() {
        SecurityUser securityUser = createSecurityUser();
        String sessionId = securityUser.getSessionId();

        String accessToken = tokenFactory.createAccessJwtToken(securityUser).token();
        securityUser = tokenFactory.parseAccessJwtToken(accessToken);
        assertThat(securityUser.getSessionId()).isNotNull().isEqualTo(sessionId);

        String newAccessToken = tokenFactory.createTokenPair(securityUser).getToken();
        securityUser = tokenFactory.parseAccessJwtToken(newAccessToken);
        assertThat(securityUser.getSessionId()).isNotNull().isNotEqualTo(sessionId);
    }

    @Test
    public void testLegalAcceptanceTokenWhenDocumentsArePending() throws Exception {
        SecurityUser securityUser = createSecurityUser();
        when(legalAcceptanceGate.isAcceptanceRequired(securityUser)).thenReturn(true);

        JwtPair tokenPair = tokenFactory.createTokenPair(securityUser);

        assertThat(tokenPair.getScope()).isEqualTo(Authority.LEGAL_ACCEPTANCE_TOKEN);
        assertThat(tokenPair.getRefreshToken()).isNull();
        checkExpirationTime(tokenPair::getToken, (int) TimeUnit.MINUTES.toSeconds(30));
        SecurityUser parsedSecurityUser = tokenFactory.parseAccessJwtToken(tokenPair.getToken());
        assertThat(parsedSecurityUser.getAuthority()).isEqualTo(Authority.LEGAL_ACCEPTANCE_TOKEN);
        assertThat(parsedSecurityUser.getId()).isEqualTo(securityUser.getId());
        assertThat(parsedSecurityUser.getTenantId()).isEqualTo(securityUser.getTenantId());
        assertThat(parsedSecurityUser.getCustomerId()).isEqualTo(securityUser.getCustomerId());
        assertThat(parsedSecurityUser.getUserPermissions()).isNull();
        verify(userPermissionsService, never()).getMergedPermissions(any(), anyBoolean());
    }

    @Test
    public void testFullTokenPairWhenNothingIsPending() {
        SecurityUser securityUser = createSecurityUser();

        JwtPair tokenPair = tokenFactory.createTokenPair(securityUser);

        assertThat(tokenPair.getScope()).isNull();
        assertThat(tokenPair.getRefreshToken()).isNotNull();
        assertThat(tokenFactory.parseAccessJwtToken(tokenPair.getToken()).getAuthority()).isEqualTo(Authority.TENANT_ADMIN);
    }

    @Test
    public void testImpersonationSurvivesAccessAndRefreshTokens() {
        SecurityUser securityUser = createSecurityUser();
        UserId impersonatedBy = new UserId(UUID.randomUUID());
        securityUser.setImpersonatedBy(impersonatedBy);

        JwtPair tokenPair = tokenFactory.createTokenPair(securityUser);

        assertThat(tokenFactory.parseAccessJwtToken(tokenPair.getToken()).getImpersonatedBy()).isEqualTo(impersonatedBy);
        assertThat(tokenFactory.parseRefreshToken(tokenPair.getRefreshToken()).getImpersonatedBy()).isEqualTo(impersonatedBy);
        assertThat(tokenFactory.parseAccessJwtToken(tokenFactory.createAccessJwtToken(createSecurityUser()).token()).getImpersonatedBy()).isNull();
    }

    private SecurityUser createSecurityUser() {
        SecurityUser securityUser = new SecurityUser();
        securityUser.setId(new UserId(UUID.randomUUID()));
        securityUser.setEmail("tenant@thingsboard.org");
        securityUser.setAuthority(Authority.TENANT_ADMIN);
        securityUser.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        securityUser.setEnabled(true);
        securityUser.setFirstName("A");
        securityUser.setLastName("B");
        securityUser.setUserPrincipal(new UserPrincipal(UserPrincipal.Type.USER_NAME, securityUser.getEmail()));
        securityUser.setCustomerId(new CustomerId(UUID.randomUUID()));
        return securityUser;
    }

    private void mockJwtSettings(JwtSettings settings) {
        AdminSettings adminJwtSettings = new AdminSettings();
        adminJwtSettings.setJsonValue(JacksonUtil.valueToTree(settings));
        when(adminSettingsService.findAdminSettingsByKey(TenantId.SYS_TENANT_ID, JwtSettingsService.ADMIN_SETTINGS_JWT_KEY))
                .thenReturn(adminJwtSettings);
    }

    private DefaultJwtSettingsService mockJwtSettingsService() {
        return new DefaultJwtSettingsService(adminSettingsService, Optional.empty(), new DefaultJwtSettingsValidator(), Optional.empty());
    }

    private void checkExpirationTime(JwtToken jwtToken, int tokenLifetime) {
        Claims claims = tokenFactory.parseTokenClaims(jwtToken.token()).getPayload();
        assertThat(claims.getExpiration()).matches(actualExpirationTime -> {
            Calendar expirationTime = Calendar.getInstance();
            expirationTime.setTime(new Date());
            expirationTime.add(Calendar.SECOND, tokenLifetime);
            if (actualExpirationTime.equals(expirationTime.getTime())) {
                return true;
            } else if (actualExpirationTime.before(expirationTime.getTime())) {
                int gap = 2;
                expirationTime.add(Calendar.SECOND, -gap);
                return actualExpirationTime.after(expirationTime.getTime());
            } else {
                return false;
            }
        });
    }

}
