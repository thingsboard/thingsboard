// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.security.system;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.api.MailService;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.permission.MergedUserPermissions;
import org.thingsboard.server.common.data.security.UserCredentials;
import org.thingsboard.server.common.data.security.model.SecuritySettings;
import org.thingsboard.server.common.data.security.model.UserPasswordPolicy;
import org.thingsboard.server.common.data.security.model.mfa.PlatformTwoFaSettings;
import org.thingsboard.server.dao.audit.AuditLogService;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.dao.settings.SecuritySettingsService;
import org.thingsboard.server.dao.user.UserService;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.token.AccessJwtToken;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;
import org.thingsboard.server.service.security.permission.UserPermissionsService;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@RunWith(MockitoJUnitRunner.class)
public class DefaultSystemSecurityServiceTest {

    @Mock
    private AdminSettingsService adminSettingsService;
    @Mock
    private BCryptPasswordEncoder encoder;
    @Mock
    private UserService userService;
    @Mock
    private MailService mailService;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private SecuritySettingsService securitySettingsService;
    @Mock
    private JwtTokenFactory tokenFactory;
    @Mock
    private UserPermissionsService userPermissionsService;
    @Mock
    private CustomerService customerService;
    @Mock
    private WhiteLabelingService whiteLabelingService;

    private DefaultSystemSecurityService systemSecurityService;

    private TenantId tenantId;
    private UserId userId;
    private UserCredentials userCredentials;
    private SecuritySettings securitySettings;
    private String username;
    private String password;
    private String encodedPassword;

    @Before
    public void setUp() {
        systemSecurityService = new DefaultSystemSecurityService(adminSettingsService, encoder, tokenFactory, userService, userPermissionsService, customerService, mailService, auditLogService, whiteLabelingService, securitySettingsService);

        tenantId = TenantId.fromUUID(UUID.randomUUID());
        userId = new UserId(UUID.randomUUID());
        username = "tenant@example.com";
        password = "correctPassword";
        encodedPassword = "$2a$10$encodedPasswordHash";

        userCredentials = new UserCredentials();
        userCredentials.setUserId(userId);
        userCredentials.setEnabled(true);
        userCredentials.setPassword(encodedPassword);
        userCredentials.setCreatedTime(System.currentTimeMillis());

        securitySettings = new SecuritySettings();
        securitySettings.setMaxFailedLoginAttempts(5);
        securitySettings.setPasswordPolicy(new UserPasswordPolicy());
    }

    @Test
    public void testValidateUserCredentials_successfulLogin() {
        when(encoder.matches(password, encodedPassword)).thenReturn(true);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password);

        verify(encoder).matches(password, encodedPassword);
        verify(userService).resetFailedLoginAttempts(tenantId, userId);
        verify(userService, never()).increaseFailedLoginAttempts(any(), any());
    }

    @Test
    public void testValidateUserCredentials_wrongPassword_incrementsFailedAttempts() {
        when(encoder.matches(password, encodedPassword)).thenReturn(false);
        when(userService.increaseFailedLoginAttempts(tenantId, userId)).thenReturn(3);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        assertThatThrownBy(() -> systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("Authentication Failed");

        verify(userService).increaseFailedLoginAttempts(tenantId, userId);
        verify(userService, never()).lockoutUserCredentials(any(), any());
    }

    @Test
    public void testValidateUserCredentials_wrongPassword_accountLocked() {
        when(encoder.matches(password, encodedPassword)).thenReturn(false);
        when(userService.increaseFailedLoginAttempts(tenantId, userId)).thenReturn(6);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        assertThatThrownBy(() -> systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password))
                .isInstanceOf(LockedException.class)
                .hasMessageContaining("locked due to security policy");

        verify(userService).increaseFailedLoginAttempts(tenantId, userId);
        verify(userService).lockoutUserCredentials(TenantId.SYS_TENANT_ID, userId);
    }

    @Test
    public void testValidateTwoFaVerification_exceededAttempts_disablesAccountOnce() {
        SecurityUser securityUser = mock(SecurityUser.class);
        when(securityUser.getTenantId()).thenReturn(tenantId);
        when(securityUser.getId()).thenReturn(userId);
        when(securityUser.getEmail()).thenReturn(username);
        PlatformTwoFaSettings twoFaSettings = new PlatformTwoFaSettings();
        twoFaSettings.setMaxVerificationFailuresBeforeUserLockout(3);
        when(userService.increaseFailedLoginAttempts(tenantId, userId)).thenReturn(3);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        assertThatThrownBy(() -> systemSecurityService.validateTwoFaVerification(securityUser, false, twoFaSettings))
                .isInstanceOf(LockedException.class);

        verify(userService, times(1)).lockoutUserCredentials(TenantId.SYS_TENANT_ID, userId);
    }

    @Test
    public void testValidateUserCredentials_wrongPassword_exactlyAtThreshold_noLock() {
        when(encoder.matches(password, encodedPassword)).thenReturn(false);
        when(userService.increaseFailedLoginAttempts(tenantId, userId)).thenReturn(5);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        assertThatThrownBy(() -> systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password))
                .isInstanceOf(BadCredentialsException.class)
                .hasMessageContaining("Authentication Failed");

        verify(userService).increaseFailedLoginAttempts(tenantId, userId);
        verify(userService, never()).lockoutUserCredentials(any(), any());
    }

    @Test
    public void testValidateUserCredentials_correctPassword_disabledUser_throwsDisabledException() {
        userCredentials.setEnabled(false);

        assertThatThrownBy(() -> systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password))
                .isInstanceOf(DisabledException.class)
                .hasMessage("User is not active");

        verify(encoder, never()).matches(any(), any());
        verify(userService, never()).increaseFailedLoginAttempts(any(), any());
    }

    @Test
    public void testValidateUserCredentials_wrongPassword_maxAttemptsDisabled() {
        securitySettings.setMaxFailedLoginAttempts(null);
        when(encoder.matches(password, encodedPassword)).thenReturn(false);
        when(userService.increaseFailedLoginAttempts(tenantId, userId)).thenReturn(100);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        assertThatThrownBy(() -> systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password))
                .isInstanceOf(BadCredentialsException.class);

        verify(userService).increaseFailedLoginAttempts(tenantId, userId);
        verify(userService, never()).lockoutUserCredentials(any(), any());
    }

    @Test
    public void testValidateUserCredentials_wrongPassword_maxAttemptsSetToZero() {
        securitySettings.setMaxFailedLoginAttempts(0);
        when(encoder.matches(password, encodedPassword)).thenReturn(false);
        when(userService.increaseFailedLoginAttempts(tenantId, userId)).thenReturn(100);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        assertThatThrownBy(() -> systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password))
                .isInstanceOf(BadCredentialsException.class);

        verify(userService).increaseFailedLoginAttempts(tenantId, userId);
        verify(userService, never()).lockoutUserCredentials(any(), any());
    }

    @Test
    public void testValidateUserCredentials_wrongPassword_withNotificationEmail() throws ThingsboardException {
        String notificationEmail = "admin@example.com";
        securitySettings.setUserLockoutNotificationEmail(notificationEmail);
        when(encoder.matches(password, encodedPassword)).thenReturn(false);
        when(userService.increaseFailedLoginAttempts(tenantId, userId)).thenReturn(6);
        when(securitySettingsService.getSecuritySettings()).thenReturn(securitySettings);

        assertThatThrownBy(() -> systemSecurityService.validateUserCredentials(tenantId, userCredentials, username, password))
                .isInstanceOf(LockedException.class);

        verify(userService).lockoutUserCredentials(TenantId.SYS_TENANT_ID, userId);
        verify(mailService).sendAccountLockoutEmail(eq(tenantId), eq(username), eq(notificationEmail), eq(5));
    }

    @Test
    public void resolveBaseUrlTakesRequestUrlWhenDifferentUrlsAreAllowed() {
        givenGeneralSettings("https://tb.example.com", false);

        ResolvedBaseUrl baseUrl = systemSecurityService.resolveBaseUrl(tenantId, null, request());

        assertThat(baseUrl.url()).isEqualTo("http://192.168.1.10:8080");
        assertThat(baseUrl.fromRequest()).isTrue();
    }

    @Test
    public void resolveBaseUrlTakesSettingsUrlWhenDifferentUrlsAreProhibited() {
        givenGeneralSettings("https://tb.example.com", true);

        ResolvedBaseUrl baseUrl = systemSecurityService.resolveBaseUrl(tenantId, null, request());

        assertThat(baseUrl.url()).isEqualTo("https://tb.example.com");
        assertThat(baseUrl.fromRequest()).isFalse();
    }

    @Test
    public void resolveBaseUrlFallsBackToRequestWhenSettingsUrlIsEmpty() {
        givenGeneralSettings("", true);

        ResolvedBaseUrl baseUrl = systemSecurityService.resolveBaseUrl(tenantId, null, request());

        assertThat(baseUrl.url()).isEqualTo("http://192.168.1.10:8080");
        assertThat(baseUrl.fromRequest()).isTrue();
        assertThat(systemSecurityService.getBaseUrl(tenantId, null, request())).isEqualTo(baseUrl.url());
    }

    private void givenGeneralSettings(String baseUrl, boolean prohibitDifferentUrl) {
        AdminSettings generalSettings = new AdminSettings();
        generalSettings.setJsonValue(JacksonUtil.newObjectNode()
                .put("baseUrl", baseUrl)
                .put("prohibitDifferentUrl", prohibitDifferentUrl));
        when(adminSettingsService.findAdminSettingsByKey(TenantId.SYS_TENANT_ID, "general")).thenReturn(generalSettings);
    }

    private static MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setScheme("http");
        request.setServerName("192.168.1.10");
        request.setServerPort(8080);
        return request;
    }

    @Test
    public void testCreateUserAccessTokenForUserOfSameTenant() throws Exception {
        User user = createUser(tenantId);
        when(userService.findUserById(tenantId, userId)).thenReturn(user);
        when(userService.findUserCredentialsByUserId(tenantId, userId)).thenReturn(userCredentials);
        when(userPermissionsService.getMergedPermissions(user, false)).thenReturn(mock(MergedUserPermissions.class));
        AccessJwtToken token = mock(AccessJwtToken.class);
        when(tokenFactory.createAccessJwtToken(any(SecurityUser.class))).thenReturn(token);

        assertThat(systemSecurityService.createUserAccessToken(tenantId, userId)).isSameAs(token);
    }

    @Test
    public void testCreateUserAccessTokenKeepsTheGivenSession() throws Exception {
        User user = createUser(tenantId);
        when(userService.findUserById(tenantId, userId)).thenReturn(user);
        when(userService.findUserCredentialsByUserId(tenantId, userId)).thenReturn(userCredentials);
        when(userPermissionsService.getMergedPermissions(user, false)).thenReturn(mock(MergedUserPermissions.class));
        AccessJwtToken token = mock(AccessJwtToken.class);
        ArgumentCaptor<SecurityUser> minted = ArgumentCaptor.forClass(SecurityUser.class);
        when(tokenFactory.createAccessJwtToken(minted.capture())).thenReturn(token);

        assertThat(systemSecurityService.createUserAccessToken(tenantId, userId, "session-1")).isSameAs(token);
        assertThat(minted.getValue().getSessionId()).isEqualTo("session-1");
        assertThat(minted.getValue().getId()).isEqualTo(userId);
    }

    @Test
    public void testCreateUserAccessTokenForASessionRefusesADisabledUser() {
        User user = createUser(tenantId);
        when(userService.findUserById(tenantId, userId)).thenReturn(user);
        when(userService.findUserCredentialsByUserId(tenantId, userId)).thenReturn(userCredentials);
        userCredentials.setEnabled(false);

        assertThatThrownBy(() -> systemSecurityService.createUserAccessToken(tenantId, userId, "session-1"))
                .isInstanceOf(DisabledException.class);

        verify(tokenFactory, never()).createAccessJwtToken(any());
    }

    @Test
    public void testCreateUserAccessTokenForUserOfOtherTenantFails() {
        when(userService.findUserById(tenantId, userId)).thenReturn(createUser(TenantId.fromUUID(UUID.randomUUID())));

        assertThatThrownBy(() -> systemSecurityService.createUserAccessToken(tenantId, userId))
                .isInstanceOfSatisfying(ThingsboardException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ThingsboardErrorCode.BAD_REQUEST_PARAMS));

        verify(tokenFactory, never()).createAccessJwtToken(any());
    }

    private User createUser(TenantId userTenantId) {
        User user = new User(userId);
        user.setTenantId(userTenantId);
        user.setEmail(username);
        return user;
    }

}
