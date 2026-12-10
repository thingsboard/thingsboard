// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.controller;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.commons.lang3.RandomStringUtils;
import org.assertj.core.data.Offset;
import org.junit.After;
import org.junit.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.UserActivationLink;
import org.thingsboard.server.common.data.UserInfo;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.pat.ApiKey;
import org.thingsboard.server.common.data.pat.ApiKeyInfo;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.UserCredentials;
import org.thingsboard.server.common.data.security.model.IpAllowlistSettings;
import org.thingsboard.server.common.data.security.model.SecuritySettings;
import org.thingsboard.server.config.ThingsboardSecurityConfiguration;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.dao.settings.IpAllowlistSettingsService;
import org.thingsboard.server.dao.user.UserCredentialsDao;
import org.thingsboard.server.service.security.auth.jwt.RefreshTokenRequest;
import org.thingsboard.server.service.security.auth.rest.LoginRequest;
import org.thingsboard.server.service.security.model.ChangePasswordRequest;
import org.thingsboard.server.service.security.permission.AccessControlService;

import java.net.URI;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
public class AuthControllerTest extends AbstractControllerTest {

    private static final String ALLOWED_IP = "198.51.100.42";
    private static final String BLOCKED_IP = "203.0.113.9";

    @Autowired
    private IpAllowlistSettingsService ipAllowlistSettingsService;

    @MockitoSpyBean
    private UserCredentialsDao userCredentialsDao;

    @MockitoSpyBean
    private AccessControlService accessControlService;

    @After
    public void tearDown() throws Exception {
        loginSysAdmin();
        updateSecuritySettings(securitySettings -> {
            securitySettings.getPasswordPolicy().setMaximumLength(72);
            securitySettings.getPasswordPolicy().setForceUserToResetPasswordIfNotValid(false);
        });
    }

    @Test
    public void testGetUser() throws Exception {
        doGet("/api/auth/user")
                .andExpect(status().isUnauthorized());

        loginSysAdmin();
        User user = getCurrentUser();
        assertThat(user.getAuthority()).isEqualTo(Authority.SYS_ADMIN);
        assertThat(user.getEmail()).isEqualTo(SYS_ADMIN_EMAIL);

        loginTenantAdmin();
        user = getCurrentUser();
        assertThat(user.getAuthority()).isEqualTo(Authority.TENANT_ADMIN);
        assertThat(user.getEmail()).isEqualTo(TENANT_ADMIN_EMAIL);

        loginCustomerUser();
        user = getCurrentUser();
        assertThat(user.getAuthority()).isEqualTo(Authority.CUSTOMER_USER);
        assertThat(user.getEmail()).isEqualTo(CUSTOMER_USER_EMAIL);
        user = getUser(customerUserId);
        assertThat(user.getAdditionalInfo().get("userCredentialsEnabled").asBoolean()).isTrue();
        assertThat(user.getAdditionalInfo().get("userActivated").asBoolean()).isTrue();
        assertThat(user.getAdditionalInfo().get("lastLoginTs").asLong()).isCloseTo(System.currentTimeMillis(), within(10000L));
        UserInfo userInfo = getUserInfo(customerUserId);
        assertThat(userInfo.getAdditionalInfo().get("lastLoginTs").asLong()).isCloseTo(System.currentTimeMillis(), within(10000L));
        assertThat(userInfo.getOwnerName()).isEqualTo("Customer");
    }

    @Test
    public void testLoginLogout() throws Exception {
        loginSysAdmin();
        User user = getCurrentUser();
        assertThat(user.getAuthority()).isEqualTo(Authority.SYS_ADMIN);
        assertThat(user.getEmail()).isEqualTo(SYS_ADMIN_EMAIL);

        TimeUnit.SECONDS.sleep(1); //We need to make sure that event for invalidating token was successfully processed;

        logout();
        doGet("/api/auth/user")
                .andExpect(status().isUnauthorized());

        resetTokens();
    }

    @Test
    public void testFailedLogin() throws Exception {
        int maxFailedLoginAttempts = 3;
        loginSysAdmin();
        updateSecuritySettings(securitySettings -> {
            securitySettings.setMaxFailedLoginAttempts(maxFailedLoginAttempts);
        });
        loginTenantAdmin();

        for (int i = 0; i < maxFailedLoginAttempts; i++) {
            String error = getErrorMessage(doPost("/api/auth/login",
                    new LoginRequest(CUSTOMER_USER_EMAIL, "IncorrectPassword"))
                    .andExpect(status().isUnauthorized()));
            assertThat(error).containsIgnoringCase("invalid username or password");
        }

        User user = getUser(customerUserId);
        assertThat(user.getAdditionalInfo().get("userCredentialsEnabled").asBoolean()).isTrue();

        String error = getErrorMessage(doPost("/api/auth/login",
                new LoginRequest(CUSTOMER_USER_EMAIL, "IncorrectPassword4"))
                .andExpect(status().isUnauthorized()));
        assertThat(error).containsIgnoringCase("account is locked");

        user = getUser(customerUserId);
        assertThat(user.getAdditionalInfo().get("userCredentialsEnabled").asBoolean()).isFalse();
    }

    @Test
    public void testRefreshToken() throws Exception {
        loginSysAdmin();
        User user = getCurrentUser();
        assertThat(user.getAuthority()).isEqualTo(Authority.SYS_ADMIN);
        assertThat(user.getEmail()).isEqualTo(SYS_ADMIN_EMAIL);

        refreshToken();
        user = getCurrentUser();
        assertThat(user.getAuthority()).isEqualTo(Authority.SYS_ADMIN);
        assertThat(user.getEmail()).isEqualTo(SYS_ADMIN_EMAIL);
    }

    @Test
    public void testShouldNotUpdatePasswordWithValueLongerThanDefaultLimit() throws Exception {
        loginTenantAdmin();
        ChangePasswordRequest changePasswordRequest = new ChangePasswordRequest();
        changePasswordRequest.setCurrentPassword("tenant");
        changePasswordRequest.setNewPassword(RandomStringUtils.secure().nextAlphanumeric(73));
        doPost("/api/auth/changePassword", changePasswordRequest)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Password must be no more than 72 characters in length.")));
    }

    @Test
    public void testShouldNotAuthorizeUserIfHisPasswordBecameTooLong() throws Exception {
        loginTenantAdmin();

        ChangePasswordRequest changePasswordRequest = new ChangePasswordRequest();
        changePasswordRequest.setCurrentPassword("tenant");
        String newPassword = RandomStringUtils.secure().nextAlphanumeric(16);
        changePasswordRequest.setNewPassword(newPassword);
        doPost("/api/auth/changePassword", changePasswordRequest)
                .andExpect(status().isOk());
        loginUser(TENANT_ADMIN_EMAIL, newPassword);

        loginSysAdmin();
        updateSecuritySettings(securitySettings -> {
            securitySettings.getPasswordPolicy().setMaximumLength(15);
            securitySettings.getPasswordPolicy().setForceUserToResetPasswordIfNotValid(true);
        });

        //try to login with user password that is not valid after security settings was updated
        doPost("/api/auth/login", new LoginRequest(TENANT_ADMIN_EMAIL, newPassword))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message", is("The entered password violates our policies. If this is your real password, please reset it.")));
    }


    @Test
    public void testShouldNotResetPasswordToTooLongValue() throws Exception {
        loginTenantAdmin();

        JsonNode resetPasswordByEmailRequest = JacksonUtil.newObjectNode()
                .put("email", TENANT_ADMIN_EMAIL);

        doPost("/api/noauth/resetPasswordByEmail", resetPasswordByEmailRequest)
                .andExpect(status().isOk());
        Thread.sleep(1000);
        doGet("/api/noauth/resetPassword?resetToken={resetToken}", this.currentResetPasswordToken)
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/login/resetPassword?resetToken=" + this.currentResetPasswordToken));

        String newPassword = RandomStringUtils.secure().nextAlphanumeric(73);
        JsonNode resetPasswordRequest = JacksonUtil.newObjectNode()
                .put("resetToken", this.currentResetPasswordToken)
                .put("password", newPassword);

        Mockito.doNothing().when(mailService).sendPasswordWasResetEmail(any(), anyString(), anyString());
        doPost("/api/noauth/resetPassword", resetPasswordRequest)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message",
                        is("Password must be no more than 72 characters in length.")));
    }

    @Test
    public void testPasswordResetLinkTtl() throws Exception {
        loginSysAdmin();
        int ttl = 24;
        updateSecuritySettings(securitySettings -> {
            securitySettings.setPasswordResetTokenTtl(ttl);
        });
        doPost("/api/noauth/resetPasswordByEmail", JacksonUtil.newObjectNode()
                .put("email", TENANT_ADMIN_EMAIL)).andExpect(status().isOk());

        UserCredentials userCredentials = userCredentialsDao.findByUserId(tenantId, tenantAdminUserId.getId());
        assertThat(userCredentials.getResetTokenExpTime()).isCloseTo(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(ttl), Offset.offset(120000L));
        userCredentials.setResetTokenExpTime(System.currentTimeMillis() - 1);
        userCredentialsDao.save(tenantId, userCredentials);

        doGet("/api/noauth/resetPassword?resetToken={resetToken}", this.currentResetPasswordToken)
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/passwordResetLinkExpired"));
        JsonNode resetPasswordRequest = JacksonUtil.newObjectNode()
                .put("resetToken", this.currentResetPasswordToken)
                .put("password", "wefwefe");
        doPost("/api/noauth/resetPassword", resetPasswordRequest).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Password reset token expired")));
    }

    @Test
    public void testActivationLinkTtl() throws Exception {
        loginSysAdmin();
        int ttl = 24;
        updateSecuritySettings(securitySettings -> {
            securitySettings.setUserActivationTokenTtl(ttl);
        });

        loginTenantAdmin();
        User user = new User();
        user.setAuthority(Authority.TENANT_ADMIN);
        user.setEmail("tenant-admin-2@thingsboard.org");
        user = doPost("/api/user", user, User.class);
        assertThat(getUser(user.getId()).getAdditionalInfo().get("userActivated").asBoolean()).isFalse();

        UserCredentials userCredentials = userCredentialsDao.findByUserId(tenantId, user.getUuidId());
        assertThat(userCredentials.getActivateTokenExpTime()).isCloseTo(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(ttl), Offset.offset(120000L));
        String initialActivationLink = getActivationLink(user);
        String initialActivationToken = StringUtils.substringAfterLast(initialActivationLink, "activateToken=");
        UserActivationLink activationLinkInfo = getActivationLinkInfo(user);
        assertThat(TimeUnit.MILLISECONDS.toHours(activationLinkInfo.ttlMs())).isCloseTo(ttl, within(1L));
        assertThat(activationLinkInfo.value()).isEqualTo(initialActivationLink);

        // expiring activation token
        userCredentials.setActivateTokenExpTime(System.currentTimeMillis() - 1);
        userCredentialsDao.save(tenantId, userCredentials);
        doGet("/api/noauth/activate?activateToken={activateToken}", initialActivationToken)
                .andExpect(status().isSeeOther())
                .andExpect(header().string(HttpHeaders.LOCATION, "/activationLinkExpired"));
        doPost("/api/noauth/activate", JacksonUtil.newObjectNode()
                .put("activateToken", initialActivationToken)
                .put("password", "wefewe")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", is("Activation token expired")));

        // checking that activation link is regenerated when requested
        UserActivationLink regeneratedActivationLink = getActivationLinkInfo(user);
        assertThat(regeneratedActivationLink.value()).isNotEqualTo(initialActivationLink);
        assertThat(TimeUnit.MILLISECONDS.toHours(regeneratedActivationLink.ttlMs())).isCloseTo(ttl, within(1L));

        // checking link renewal if less than 15 minutes before expiration
        userCredentials = userCredentialsDao.findByUserId(tenantId, user.getUuidId());
        userCredentials.setActivateTokenExpTime(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(30));
        userCredentialsDao.save(tenantId, userCredentials);
        activationLinkInfo = getActivationLinkInfo(user);
        assertThat(activationLinkInfo.value()).isEqualTo(regeneratedActivationLink.value());
        assertThat(TimeUnit.MILLISECONDS.toMinutes(activationLinkInfo.ttlMs())).isCloseTo(30, within(1L));

        userCredentials.setActivateTokenExpTime(System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(10));
        userCredentialsDao.save(tenantId, userCredentials);
        UserActivationLink newActivationLink = getActivationLinkInfo(user);
        assertThat(newActivationLink.value()).isNotEqualTo(regeneratedActivationLink.value());
        assertThat(TimeUnit.MILLISECONDS.toHours(newActivationLink.ttlMs())).isCloseTo(ttl, within(1L));
        String newActivationToken = StringUtils.substringAfterLast(newActivationLink.value(), "activateToken=");

        userCredentials = userCredentialsDao.findByUserId(tenantId, user.getUuidId());
        assertThat(userCredentials.getActivateTokenExpTime()).isCloseTo(System.currentTimeMillis() + TimeUnit.HOURS.toMillis(ttl), Offset.offset(120000L));

        doPost("/api/noauth/activate", JacksonUtil.newObjectNode()
                .put("activateToken", newActivationToken)
                .put("password", "wefewe")).andExpect(status().isOk());
        assertThat(getUser(user.getId()).getAdditionalInfo().get("userActivated").asBoolean()).isTrue();
    }

    @Test
    public void testActivationLinkRequiresWritePermissionOnUser() throws Exception {
        loginTenantAdmin();
        User user = new User();
        user.setAuthority(Authority.TENANT_ADMIN);
        user.setEmail("pending-user@thingsboard.org");
        user = doPost("/api/user", user, User.class);

        doThrow(new ThingsboardException("You don't have permission to perform this operation!", ThingsboardErrorCode.PERMISSION_DENIED))
                .when(accessControlService).checkPermission(any(), eq(Resource.USER), eq(Operation.WRITE), eq(user.getId()), any());

        doGet("/api/user/" + user.getId() + "/activationLinkInfo").andExpect(status().isForbidden());
        doGet("/api/user/" + user.getId() + "/activationLink").andExpect(status().isForbidden());
        doPost("/api/user/sendActivationMail?email=" + user.getEmail()).andExpect(status().isForbidden());

        Mockito.reset(accessControlService);
        assertThat(getActivationLinkInfo(user).value()).isNotBlank();
        doPost("/api/user/sendActivationMail?email=" + user.getEmail()).andExpect(status().isOk());
    }

    @Test
    public void testGetPageWithoutRedirect() throws Exception {
        doGet("/login").andExpect(status().isOk());
        doGet("/home").andExpect(status().isOk());
    }

    @Test
    public void testSysAdminPasswordLoginRestrictedByIpAllowlist() throws Exception {
        withSysAdminIpAllowlist(() -> {
            // same answer as a wrong password, so a blocked network can't tell which emails are system administrators
            assertInvalidCredentials(login(SYS_ADMIN_PASSWORD, BLOCKED_IP, null));
            assertInvalidCredentials(login("WrongPassword", BLOCKED_IP, null));
            login(SYS_ADMIN_PASSWORD, ALLOWED_IP, null).andExpect(status().isOk());
            login(SYS_ADMIN_PASSWORD, "127.0.0.1", null).andExpect(status().isOk());
        });
    }

    @Test
    public void testSysAdminForwardedForCountsOnlyFromTrustedProxy() throws Exception {
        withSysAdminIpAllowlist(() -> {
            // loopback is the trusted proxy here
            assertInvalidCredentials(login(SYS_ADMIN_PASSWORD, BLOCKED_IP, "127.0.0.1"));
            assertInvalidCredentials(login(SYS_ADMIN_PASSWORD, BLOCKED_IP, ALLOWED_IP));
            assertInvalidCredentials(login(SYS_ADMIN_PASSWORD, "127.0.0.1", BLOCKED_IP));
            login(SYS_ADMIN_PASSWORD, "127.0.0.1", BLOCKED_IP + ", " + ALLOWED_IP).andExpect(status().isOk());
        });
    }

    @Test
    public void testSysAdminForwardedHeaderCountsFromTrustedProxy() throws Exception {
        withSysAdminIpAllowlist(() -> {
            assertInvalidCredentials(mockMvc.perform(fromIp(loginRequest(SYS_ADMIN_PASSWORD).header("Forwarded", "for=" + BLOCKED_IP), "127.0.0.1")));
            mockMvc.perform(fromIp(loginRequest(SYS_ADMIN_PASSWORD).header("Forwarded", "for=\"" + ALLOWED_IP + ":4711\";proto=https"), "127.0.0.1"))
                    .andExpect(status().isOk());
            // with both headers the proxy's own one can't be told apart, so the client is unknown
            assertInvalidCredentials(mockMvc.perform(fromIp(loginRequest(SYS_ADMIN_PASSWORD).header("Forwarded", "for=" + ALLOWED_IP), "127.0.0.1", ALLOWED_IP)));
        });
    }

    @Test
    public void testSysAdminAccessTokenRestrictedByIpAllowlist() throws Exception {
        loginSysAdmin();
        String sysAdminToken = token;
        withSysAdminIpAllowlist(() -> {
            assertExplainedDenial(mockMvc.perform(fromIp(withAuthorization("Bearer " + sysAdminToken), BLOCKED_IP, null)));
            mockMvc.perform(fromIp(withAuthorization("Bearer " + sysAdminToken), ALLOWED_IP, null)).andExpect(status().isOk());
        });
    }

    @Test
    public void testSysAdminRefreshTokenRestrictedByIpAllowlist() throws Exception {
        loginSysAdmin();
        String sysAdminRefreshToken = refreshToken;
        withSysAdminIpAllowlist(() -> {
            assertExplainedDenial(mockMvc.perform(fromIp(refreshRequest(sysAdminRefreshToken), BLOCKED_IP, null)));
            mockMvc.perform(fromIp(refreshRequest(sysAdminRefreshToken), ALLOWED_IP, null)).andExpect(status().isOk());
        });
    }

    @Test
    public void testSysAdminApiKeyRestrictedByIpAllowlist() throws Exception {
        loginSysAdmin();
        String apiKey = ThingsboardSecurityConfiguration.API_KEY_HEADER_PREFIX + createSysAdminApiKey();
        withSysAdminIpAllowlist(() -> {
            assertExplainedDenial(mockMvc.perform(fromIp(withAuthorization(apiKey), BLOCKED_IP, null)));
            mockMvc.perform(fromIp(withAuthorization(apiKey), ALLOWED_IP, null)).andExpect(status().isOk());
        });
    }

    @Test
    public void testOtherAuthoritiesNotRestrictedByIpAllowlist() throws Exception {
        withSysAdminIpAllowlist(() -> {
            MockHttpServletRequestBuilder tenantLogin = post("/api/auth/login").contentType(contentType).content(json(new LoginRequest(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD)));
            mockMvc.perform(fromIp(tenantLogin, BLOCKED_IP, null)).andExpect(status().isOk());
        });
    }

    @Test
    public void testInvalidStoredIpAllowlistKeepsLoopbackAccess() throws Exception {
        loginSysAdmin();
        IpAllowlistSettings invalid = new IpAllowlistSettings();
        invalid.setIpAllowlist(List.of("not-an-ip"));
        ipAllowlistSettingsService.saveIpAllowlistSettings(invalid);
        try {
            assertInvalidCredentials(login(SYS_ADMIN_PASSWORD, ALLOWED_IP, null));
            login(SYS_ADMIN_PASSWORD, "127.0.0.1", null).andExpect(status().isOk());
        } finally {
            clearIpAllowlist();
        }
    }

    @Test
    public void testSysAdminWebSocketRestrictedByIpAllowlist() throws Exception {
        loginSysAdmin();
        String sysAdminApiKey = createSysAdminApiKey();
        withSysAdminIpAllowlist(() -> {
            // the test client connects over loopback, which is a trusted proxy, so its X-Forwarded-For decides
            TbTestWebSocketClient authCmdClient = wsClient("/api/ws", BLOCKED_IP);
            authCmdClient.authenticate(token);
            assertThat(authCmdClient.waitForClose()).isTrue();

            TbTestWebSocketClient apiKeyClient = wsClient("/api/ws", BLOCKED_IP);
            apiKeyClient.authenticateWithApiKey(sysAdminApiKey);
            assertThat(apiKeyClient.waitForClose()).isTrue();

            TbTestWebSocketClient queryTokenClient = new TbTestWebSocketClient(new URI(WS_URL + serverPort + "/api/ws?token=" + token));
            queryTokenClient.addHeader("X-Forwarded-For", BLOCKED_IP);
            queryTokenClient.connectBlocking(TIMEOUT, TimeUnit.SECONDS);
            assertThat(queryTokenClient.waitForClose()).isTrue();

            TbTestWebSocketClient allowedClient = wsClient("/api/ws", ALLOWED_IP);
            allowedClient.authenticate(token);
            await().during(1, TimeUnit.SECONDS).atMost(TIMEOUT, TimeUnit.SECONDS).until(allowedClient::isOpen);
            allowedClient.closeBlocking();
        });
    }

    private TbTestWebSocketClient wsClient(String path, String forwardedFor) throws Exception {
        TbTestWebSocketClient client = new TbTestWebSocketClient(new URI(WS_URL + serverPort + path));
        client.addHeader("X-Forwarded-For", forwardedFor);
        assertThat(client.connectBlocking(TIMEOUT, TimeUnit.SECONDS)).isTrue();
        return client;
    }

    private String createSysAdminApiKey() throws Exception {
        ApiKeyInfo apiKeyInfo = new ApiKeyInfo();
        apiKeyInfo.setDescription("IP allowlist test");
        apiKeyInfo.setEnabled(true);
        apiKeyInfo.setUserId(currentUserId);
        return doPost("/api/apiKey", apiKeyInfo, ApiKey.class).getValue();
    }

    private ResultActions login(String password, String remoteAddr, String forwardedFor) throws Exception {
        return mockMvc.perform(fromIp(loginRequest(password), remoteAddr, forwardedFor));
    }

    private MockHttpServletRequestBuilder loginRequest(String password) throws Exception {
        return post("/api/auth/login").contentType(contentType).content(json(new LoginRequest(SYS_ADMIN_EMAIL, password)));
    }

    // a token or key holder already proved who they are, so they're told why
    private void assertExplainedDenial(ResultActions result) throws Exception {
        assertThat(getErrorMessage(result.andExpect(status().isUnauthorized()))).contains("not allowed from your IP address");
    }

    private MockHttpServletRequestBuilder withAuthorization(String value) {
        return get("/api/auth/user").header(ThingsboardSecurityConfiguration.AUTHORIZATION_HEADER, value);
    }

    private MockHttpServletRequestBuilder refreshRequest(String refreshToken) throws Exception {
        return post("/api/auth/token").contentType(contentType).content(json(new RefreshTokenRequest(refreshToken)));
    }

    private void assertInvalidCredentials(ResultActions result) throws Exception {
        result.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message", is("Invalid username or password")));
    }

    private void updateSecuritySettings(Consumer<SecuritySettings> updater) throws Exception {
        SecuritySettings securitySettings = doGet("/api/admin/securitySettings", SecuritySettings.class);
        updater.accept(securitySettings);
        doPost("/api/admin/securitySettings", securitySettings).andExpect(status().isOk());
    }

    private User getCurrentUser() throws Exception {
        return doGet("/api/auth/user", User.class);
    }

    private User getUser(UserId id) throws Exception {
        return doGet("/api/user/" + id, User.class);
    }

    private UserInfo getUserInfo(UserId id) throws Exception {
        return doGet("/api/user/info/" + id, UserInfo.class);
    }

    private String getActivationLink(User user) throws Exception {
        return doGet("/api/user/" + user.getId() + "/activationLink", String.class);
    }

    private UserActivationLink getActivationLinkInfo(User user) throws Exception {
        return doGet("/api/user/" + user.getId() + "/activationLinkInfo", UserActivationLink.class);
    }

}
