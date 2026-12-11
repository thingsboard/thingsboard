// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ai.transport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.DisabledException;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.model.JwtSettings;
import org.thingsboard.server.service.security.auth.TokenOutdatingService;
import org.thingsboard.server.service.security.auth.jwt.settings.JwtSettingsService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;
import org.thingsboard.server.service.security.permission.UserPermissionsService;
import org.thingsboard.server.service.security.system.SystemSecurityService;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

class TbAiCallbackTokensTest {

    private static final String BEARER = "Bearer ";

    private final JwtSettings jwtSettings = new JwtSettings();
    private final TokenOutdatingService outdating = mock(TokenOutdatingService.class);
    private final SystemSecurityService systemSecurityService = mock(SystemSecurityService.class);
    private JwtTokenFactory tokenFactory;
    private TbAiCallbackTokens callbackTokens;
    private SecurityUser user;

    @BeforeEach
    void setUp() throws Exception {
        jwtSettings.setTokenIssuer("tb");
        jwtSettings.setTokenSigningKey(Base64.getEncoder().encodeToString("a-test-signing-key-that-is-long-enough-for-hs512-signatures-0123456789"
                .getBytes(StandardCharsets.UTF_8)));
        jwtSettings.setTokenExpirationTime(600);
        jwtSettings.setRefreshTokenExpTime(3600);
        JwtSettingsService settingsService = mock(JwtSettingsService.class);
        given(settingsService.getJwtSettings()).willReturn(jwtSettings);
        tokenFactory = new JwtTokenFactory(settingsService, mock(UserPermissionsService.class));
        callbackTokens = new TbAiCallbackTokens(systemSecurityService, tokenFactory, outdating, settingsService);

        user = new SecurityUser();
        user.setId(new UserId(UUID.randomUUID()));
        user.setEmail("tenant@thingsboard.org");
        user.setAuthority(Authority.TENANT_ADMIN);
        user.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        user.setCustomerId(new CustomerId(CustomerId.NULL_UUID));
        user.setEnabled(true);
        user.setUserPrincipal(new UserPrincipal(UserPrincipal.Type.USER_NAME, user.getEmail()));
        user.setSessionId(UUID.randomUUID().toString());
        given(systemSecurityService.createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId()))
                .willAnswer(invocation -> tokenFactory.createAccessJwtToken(user));
    }

    @Test
    void shouldRenewTheTokenForTheSameUserAndSession_whenItExpiresDuringTheTurn() {
        String original = expiringToken();

        String renewed = unbearer(callbackTokens.header(context(original)));

        assertThat(renewed).isNotEqualTo(original);
        SecurityUser parsed = tokenFactory.parseAccessJwtToken(renewed);
        assertThat(parsed.getId()).isEqualTo(user.getId());
        assertThat(parsed.getSessionId()).isEqualTo(user.getSessionId());
        assertThat(parsed.getTenantId()).isEqualTo(user.getTenantId());
        assertThat(parsed.getAuthority()).isEqualTo(Authority.TENANT_ADMIN);
        assertThat(tokenFactory.parseTokenClaims(renewed).getPayload().getExpiration())
                .isAfter(tokenFactory.parseTokenClaims(original).getPayload().getExpiration());
    }

    @Test
    void shouldReuseTheRenewedTokenWithoutMintingAgain_onTheNextCallOfTheTurn() throws Exception {
        String original = expiringToken();

        String first = callbackTokens.header(context(original));
        String second = callbackTokens.header(context(original));

        assertThat(second).isEqualTo(first);
        then(systemSecurityService).should(times(1)).createUserAccessToken(any(), any(), anyString());
    }

    @Test
    void shouldKeepUsingTheRenewedToken_whenTheOriginalHasExpiredSince() throws Exception {
        jwtSettings.setTokenExpirationTime(3);
        String original = token();
        jwtSettings.setTokenExpirationTime(7200);
        String renewed = callbackTokens.header(context(original));
        assertThat(renewed).isNotEqualTo(BEARER + original);

        Thread.sleep(3100);
        String later = callbackTokens.header(context(original));

        assertThat(later).isEqualTo(renewed);
        assertThat(tokenFactory.parseAccessJwtToken(unbearer(later)).getId()).isEqualTo(user.getId());
        then(systemSecurityService).should(times(1)).createUserAccessToken(any(), any(), anyString());
    }

    @Test
    void shouldRenewATokenWithMoreThanHalfItsLifetimeLeft_whenItCouldExpireDuringAnApprovalWait() {
        jwtSettings.setTokenExpirationTime(22 * 60);
        String original = token();
        jwtSettings.setTokenExpirationTime(40 * 60);

        assertThat(callbackTokens.header(context(original))).isNotEqualTo(BEARER + original);
    }

    @Test
    void shouldKeepTheToken_whenItOutlivesTheTurn() throws Exception {
        jwtSettings.setTokenExpirationTime(7200);
        String original = token();

        assertThat(callbackTokens.header(context(original))).isEqualTo(BEARER + original);
        then(systemSecurityService).should(never()).createUserAccessToken(any(), any(), any());
    }

    @Test
    void shouldNotRenewAFreshToken_whenTheConfiguredLifetimeIsShort() throws Exception {
        jwtSettings.setTokenExpirationTime(60);
        String original = token();

        assertThat(callbackTokens.header(context(original))).isEqualTo(BEARER + original);
        then(systemSecurityService).should(never()).createUserAccessToken(any(), any(), any());
    }

    @Test
    void shouldNotTryToRenew_whenTheRenewedTokenHasAlreadyExpired() throws Exception {
        jwtSettings.setTokenExpirationTime(30);
        String original = token();
        jwtSettings.setTokenExpirationTime(100);
        given(systemSecurityService.createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId()))
                .willAnswer(invocation -> {
                    jwtSettings.setTokenExpirationTime(2);
                    var shortLived = tokenFactory.createAccessJwtToken(user);
                    jwtSettings.setTokenExpirationTime(100);
                    return shortLived;
                });
        String renewed = callbackTokens.header(context(original));
        assertThat(renewed).isNotEqualTo(BEARER + original);

        Thread.sleep(2100);
        String later = callbackTokens.header(context(original));

        assertThat(later).isEqualTo(renewed);
        then(systemSecurityService).should(times(1)).createUserAccessToken(any(), any(), anyString());
        then(outdating).should(times(1)).isOutdated(anyString(), any());
    }

    @Test
    void shouldKeepTheToken_whenTheUserLoggedOutOrWasDisabledFromTheUserPage() throws Exception {
        String original = expiringToken();
        given(outdating.isOutdated(original, user.getId())).willReturn(true);

        assertThat(callbackTokens.header(context(original))).isEqualTo(BEARER + original);
        then(outdating).should().isOutdated(original, user.getId());
        then(systemSecurityService).should(never()).createUserAccessToken(any(), any(), any());
    }

    @Test
    void shouldKeepTheToken_whenTheAccountWasLockedOut() throws Exception {
        String original = expiringToken();
        given(systemSecurityService.createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId()))
                .willThrow(new DisabledException("User is not active"));

        assertThat(callbackTokens.header(context(original))).isEqualTo(BEARER + original);
        then(systemSecurityService).should().createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId());
    }

    @Test
    void shouldKeepTheToken_whenTheUserWasDeleted() throws Exception {
        String original = expiringToken();
        given(systemSecurityService.createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId()))
                .willThrow(new ThingsboardException("Configured user was not found", ThingsboardErrorCode.BAD_REQUEST_PARAMS));

        assertThat(callbackTokens.header(context(original))).isEqualTo(BEARER + original);
        then(systemSecurityService).should().createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId());
    }

    @Test
    void shouldKeepTheToken_whenMintingFails() throws Exception {
        String original = expiringToken();
        given(systemSecurityService.createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId()))
                .willThrow(new IllegalStateException("signing key is not available"));

        assertThat(callbackTokens.header(context(original))).isEqualTo(BEARER + original);
        then(systemSecurityService).should().createUserAccessToken(user.getTenantId(), user.getId(), user.getSessionId());
    }

    @Test
    void shouldNotRenew_whenTheUserIsAPublicUser() throws Exception {
        user.setUserPrincipal(new UserPrincipal(UserPrincipal.Type.PUBLIC_ID, UUID.randomUUID().toString()));
        String original = expiringToken();

        assertThat(callbackTokens.header(context(original))).isEqualTo(BEARER + original);
        then(outdating).should(never()).isOutdated(anyString(), any());
        then(systemSecurityService).should(never()).createUserAccessToken(any(), any(), any());
    }

    @Test
    void shouldKeepTheToken_whenItIsNotAValidToken() {
        assertThat(callbackTokens.header(context("not-a-jwt"))).isEqualTo(BEARER + "not-a-jwt");
    }

    private String token() {
        return tokenFactory.createAccessJwtToken(user).token();
    }

    private String expiringToken() {
        String token = token();
        jwtSettings.setTokenExpirationTime(7200);
        return token;
    }

    private static String unbearer(String header) {
        return header.substring(BEARER.length());
    }

    private TbAiTurnContext context(String token) {
        return new TbAiTurnContext(user, BEARER + token, "en-US", () -> "ai-token", "https://tb.example.com");
    }

}
