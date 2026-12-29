// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import org.assertj.core.data.Offset;
import org.awaitility.Awaitility;
import org.junit.After;
import org.junit.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.http.HttpHeaders;
import org.apache.commons.lang3.RandomStringUtils;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.UserActivationLink;
import org.thingsboard.server.common.data.UserInfo;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.group.EntityGroupInfo;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.notification.Notification;
import org.thingsboard.server.common.data.notification.NotificationDeliveryMethod;
import org.thingsboard.server.common.data.notification.NotificationRequest;
import org.thingsboard.server.common.data.notification.NotificationType;
import org.thingsboard.server.common.data.notification.settings.UserNotificationSettings;
import org.thingsboard.server.common.data.notification.targets.NotificationTarget;
import org.thingsboard.server.common.data.notification.template.NotificationTemplate;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.pat.ApiKey;
import org.thingsboard.server.common.data.pat.ApiKeyInfo;
import org.thingsboard.server.common.data.permission.GroupPermissionInfo;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.UserCredentials;
import org.thingsboard.server.common.data.security.model.SecuritySettings;
import org.thingsboard.server.dao.notification.DefaultNotifications;
import org.thingsboard.server.dao.notification.NotificationDao;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.dao.user.UserCredentialsDao;
import org.thingsboard.server.service.security.auth.rest.LoginRequest;
import org.thingsboard.server.service.security.model.ChangePasswordRequest;
import org.thingsboard.server.service.security.permission.AccessControlService;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DaoSqlTest
public class AuthControllerTest extends AbstractControllerTest {

    @MockitoSpyBean
    private UserCredentialsDao userCredentialsDao;

    @MockitoSpyBean
    private AccessControlService accessControlService;

    @Autowired
    private NotificationDao notificationDao;

    @Autowired
    private DefaultNotifications defaultNotifications;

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
    public void testDeleteCurrentUser_readOnlyCustomerUser() throws Exception {
        String email = "self-delete-customer@thingsboard.org";
        loginTenantAdmin();
        EntityGroupInfo customerUsers = findGroupByOwnerIdTypeAndName(customerId, EntityType.USER, EntityGroup.GROUP_CUSTOMER_USERS_NAME);
        User user = createUser(newUser(Authority.CUSTOMER_USER, email), "testPassword1", customerUsers.getId());

        login(email, "testPassword1");
        doDelete("/api/user/" + user.getId())
                .andExpect(status().isForbidden());
        TimeUnit.SECONDS.sleep(1);
        doDelete("/api/auth/user")
                .andExpect(status().isOk());
        doGet("/api/auth/user")
                .andExpect(status().isUnauthorized());

        resetTokens();
        doPost("/api/auth/login", new LoginRequest(email, "testPassword1"))
                .andExpect(status().isUnauthorized());

        loginTenantAdmin();
        doGet("/api/user/" + user.getId())
                .andExpect(status().isNotFound());
    }

    @Test
    public void testDeleteCurrentUser_notLastTenantAdmin() throws Exception {
        String email = "self-delete-tenant-admin@thingsboard.org";
        loginTenantAdmin();
        EntityGroupInfo tenantAdmins = findGroupByOwnerIdTypeAndName(tenantId, EntityType.USER, EntityGroup.GROUP_TENANT_ADMINS_NAME);
        User user = createUser(newUser(Authority.TENANT_ADMIN, email), "testPassword1", tenantAdmins.getId());

        login(email, "testPassword1");
        doDelete("/api/auth/user")
                .andExpect(status().isOk());

        loginTenantAdmin();
        doGet("/api/user/" + user.getId())
                .andExpect(status().isNotFound());
    }

    @Test
    public void testDeleteCurrentUser_lastTenantAdmin() throws Exception {
        createDifferentTenant();

        doDelete("/api/auth/user")
                .andExpect(status().isBadRequest())
                .andExpect(statusReason(containsString("At least one tenant administrator must remain!")));
        assertThat(getCurrentUser().getId()).isEqualTo(savedDifferentTenantUser.getId());
    }

    @Test
    public void testDeleteCurrentUser_lastActiveTenantAdmin() throws Exception {
        createDifferentTenant();
        EntityGroupInfo tenantAdmins = findGroupByOwnerIdTypeAndName(differentTenantId, EntityType.USER, EntityGroup.GROUP_TENANT_ADMINS_NAME);
        User pendingAdmin = new User();
        pendingAdmin.setAuthority(Authority.TENANT_ADMIN);
        pendingAdmin.setTenantId(differentTenantId);
        pendingAdmin.setEmail("self-delete-pending-admin@thingsboard.org");
        doPost("/api/user?sendActivationMail=false&entityGroupId=" + tenantAdmins.getId(), pendingAdmin)
                .andExpect(status().isOk());

        doDelete("/api/auth/user")
                .andExpect(status().isBadRequest())
                .andExpect(statusReason(containsString("At least one tenant administrator must remain!")));
        assertThat(getCurrentUser().getId()).isEqualTo(savedDifferentTenantUser.getId());
    }

    @Test
    public void testDeleteCurrentUser_sysAdminForbidden() throws Exception {
        loginSysAdmin();

        doDelete("/api/auth/user")
                .andExpect(status().isForbidden());
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isForbidden());
        assertThat(getCurrentUser().getEmail()).isEqualTo(SYS_ADMIN_EMAIL);
    }

    @Test
    public void testDeleteCurrentUser_withoutProfilePermission() throws Exception {
        String email = "self-delete-no-profile@thingsboard.org";
        loginTenantAdmin();
        createAccountDeletionRequestTemplate();
        User user = createUser(newUser(Authority.CUSTOMER_USER, email), "testPassword1");

        login(email, "testPassword1");
        doDelete("/api/auth/user")
                .andExpect(status().isForbidden());
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isOk());

        Awaitility.await().atMost(30, TimeUnit.SECONDS)
                .until(() -> !findAccountDeletionRequests(customerAdminUserId).isEmpty());
        assertThat(findAccountDeletionRequests(tenantAdminUserId)).isEmpty();
        Notification notification = findAccountDeletionRequests(customerAdminUserId).get(0);
        assertThat(notification.getText()).contains(email);
        assertThat(notification.getAdditionalConfig().get("actionButtonConfig").get("link").asText())
                .isEqualTo("/users/all/" + user.getId());

        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isTooManyRequests());

        loginTenantAdmin();
        doGet("/api/user/" + user.getId())
                .andExpect(status().isOk());
    }

    @Test
    public void testRequestCurrentUserDeletion_nearestAdministratorsNotified() throws Exception {
        loginTenantAdmin();
        createAccountDeletionRequestTemplate();

        requestSubCustomerUserDeletion("self-delete-sub-customer-1@thingsboard.org");
        awaitAccountDeletionRequests(subCustomerAdminUserId, 1);
        assertThat(findAccountDeletionRequests(customerAdminUserId)).isEmpty();
        assertThat(findAccountDeletionRequests(tenantAdminUserId)).isEmpty();

        // no active administrators in the sub-customer
        disableUser(subCustomerAdminUserId);
        requestSubCustomerUserDeletion("self-delete-sub-customer-2@thingsboard.org");
        awaitAccountDeletionRequests(customerAdminUserId, 1);
        assertThat(findAccountDeletionRequests(tenantAdminUserId)).isEmpty();

        // the customer administrators are not allowed to delete users
        deleteCustomerAdminsPermissions(customerId);
        requestSubCustomerUserDeletion("self-delete-sub-customer-3@thingsboard.org");
        awaitAccountDeletionRequests(tenantAdminUserId, 1);

        assertThat(findAccountDeletionRequests(subCustomerAdminUserId)).hasSize(1);
        assertThat(findAccountDeletionRequests(customerAdminUserId)).hasSize(1);
    }

    @Test
    public void testRequestCurrentUserDeletion_administratorDisabledNotification() throws Exception {
        String email = "self-delete-notification-disabled@thingsboard.org";
        loginTenantAdmin();
        createAccountDeletionRequestTemplate();
        createUser(newUser(Authority.CUSTOMER_USER, email), "testPassword1");

        loginCustomerAdminUser();
        UserNotificationSettings.NotificationPref pref = UserNotificationSettings.NotificationPref.createDefault();
        pref.getEnabledDeliveryMethods().put(NotificationDeliveryMethod.WEB, false);
        doPost("/api/notification/settings/user", new UserNotificationSettings(Map.of(NotificationType.ACCOUNT_DELETION_REQUEST, pref)))
                .andExpect(status().isOk());

        login(email, "testPassword1");
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isOk());
        awaitAccountDeletionRequests(tenantAdminUserId, 1);
        assertThat(findAccountDeletionRequests(customerAdminUserId)).isEmpty();
    }

    @Test
    public void testRequestCurrentUserDeletion_requesterIsNotNotified() throws Exception {
        String email = "self-delete-admin-no-profile@thingsboard.org";
        loginTenantAdmin();
        createAccountDeletionRequestTemplate();
        User user = createUser(newUser(Authority.TENANT_ADMIN, email), "testPassword1");

        login(email, "testPassword1");
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isOk());

        Awaitility.await().atMost(30, TimeUnit.SECONDS)
                .until(() -> !findAccountDeletionRequests(tenantAdminUserId).isEmpty());
        assertThat(findAccountDeletionRequests(user.getId())).isEmpty();
    }

    @Test
    public void testRequestCurrentUserDeletion_withProfilePermissionForbidden() throws Exception {
        loginTenantAdmin();
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isForbidden());

        loginCustomerAdminUser();
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isForbidden());
    }

    @Test
    public void testDeleteCurrentUser_apiKeyForbidden() throws Exception {
        String email = "self-delete-api-key@thingsboard.org";
        loginTenantAdmin();
        EntityGroupInfo customerUsers = findGroupByOwnerIdTypeAndName(customerId, EntityType.USER, EntityGroup.GROUP_CUSTOMER_USERS_NAME);
        User user = createUser(newUser(Authority.CUSTOMER_USER, email), "testPassword1", customerUsers.getId());
        ApiKeyInfo apiKeyInfo = new ApiKeyInfo();
        apiKeyInfo.setUserId(user.getId());
        apiKeyInfo.setDescription("Self delete");
        apiKeyInfo.setEnabled(true);
        ApiKey apiKey = doPost("/api/apiKey", apiKeyInfo, ApiKey.class);

        setApiKey(apiKey.getValue());
        doGetWithApiKey("/api/auth/user")
                .andExpect(status().isOk());
        doDeleteWithApiKey("/api/auth/user")
                .andExpect(status().isForbidden());
        resetApiKey();

        loginTenantAdmin();
        doGet("/api/user/" + user.getId())
                .andExpect(status().isOk());
    }

    @Test
    public void testRequestCurrentUserDeletion_apiKeyForbidden() throws Exception {
        loginTenantAdmin();
        User user = createUser(newUser(Authority.CUSTOMER_USER, "self-delete-request-api-key@thingsboard.org"), "testPassword1");
        ApiKeyInfo apiKeyInfo = new ApiKeyInfo();
        apiKeyInfo.setUserId(user.getId());
        apiKeyInfo.setDescription("Self delete request");
        apiKeyInfo.setEnabled(true);
        ApiKey apiKey = doPost("/api/apiKey", apiKeyInfo, ApiKey.class);

        setApiKey(apiKey.getValue());
        doGetWithApiKey("/api/auth/user")
                .andExpect(status().isOk());
        doPostWithApiKey("/api/auth/user/deletionRequest", "", null)
                .andExpect(status().isForbidden());
        resetApiKey();
    }

    @Test
    public void testDeleteCurrentUser_publicUserForbidden() throws Exception {
        loginTenantAdmin();
        EntityGroup group = new EntityGroup();
        group.setName("Self delete public group");
        group.setType(EntityType.DEVICE);
        EntityGroupInfo savedGroup = doPost("/api/entityGroup", group, EntityGroupInfo.class);
        doPost("/api/entityGroup/" + savedGroup.getId() + "/makePublic")
                .andExpect(status().isOk());
        String publicId = doGet("/api/entityGroup/" + savedGroup.getId(), EntityGroupInfo.class)
                .getAdditionalInfo().get("publicCustomerId").asText();

        resetTokens();
        JsonNode tokens = doPost("/api/auth/login/public", JacksonUtil.toJsonNode("{\"publicId\": \"" + publicId + "\"}"), JsonNode.class);
        token = tokens.get("token").asText();
        doDelete("/api/auth/user")
                .andExpect(status().isForbidden());
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isForbidden());
    }

    @Test
    public void testDeleteCurrentUser_notificationsDeleted() throws Exception {
        String email = "self-delete-notifications@thingsboard.org";
        loginTenantAdmin();
        EntityGroupInfo customerUsers = findGroupByOwnerIdTypeAndName(customerId, EntityType.USER, EntityGroup.GROUP_CUSTOMER_USERS_NAME);
        User user = createUser(newUser(Authority.CUSTOMER_USER, email), "testPassword1", customerUsers.getId());

        NotificationTarget target = createNotificationTarget(user.getId());
        NotificationTemplate template = createNotificationTemplate(NotificationType.GENERAL, "Subject", "Text", NotificationDeliveryMethod.WEB);
        doPost("/api/notification/request", NotificationRequest.builder()
                .targets(List.of(target.getUuidId()))
                .templateId(template.getId())
                .build(), NotificationRequest.class);
        Awaitility.await().atMost(30, TimeUnit.SECONDS)
                .until(() -> !findNotifications(user.getId()).isEmpty());

        login(email, "testPassword1");
        doDelete("/api/auth/user")
                .andExpect(status().isOk());

        assertThat(findNotifications(user.getId())).isEmpty();
    }

    private User newUser(Authority authority, String email) {
        User user = new User();
        user.setAuthority(authority);
        user.setTenantId(authority == Authority.SYS_ADMIN ? TenantId.SYS_TENANT_ID : tenantId);
        if (authority == Authority.CUSTOMER_USER) {
            user.setCustomerId(customerId);
        }
        user.setEmail(email);
        return user;
    }

    private void createAccountDeletionRequestTemplate() {
        defaultNotifications.create(tenantId, DefaultNotifications.accountDeletionRequest);
    }

    private void requestSubCustomerUserDeletion(String email) throws Exception {
        loginTenantAdmin();
        User user = newUser(Authority.CUSTOMER_USER, email);
        user.setCustomerId(subCustomerId);
        createUser(user, "testPassword1");
        login(email, "testPassword1");
        doPost("/api/auth/user/deletionRequest")
                .andExpect(status().isOk());
    }

    private void disableUser(UserId userId) throws Exception {
        loginTenantAdmin();
        doPost("/api/user/" + userId + "/userCredentialsEnabled?userCredentialsEnabled=false")
                .andExpect(status().isOk());
    }

    private void deleteCustomerAdminsPermissions(CustomerId customerId) throws Exception {
        loginTenantAdmin();
        EntityGroupId userGroupId = findCustomerAdminsGroup(customerId).getId();
        List<GroupPermissionInfo> permissions = doGetTyped("/api/userGroup/" + userGroupId + "/groupPermissions?", new TypeReference<>() {});
        for (GroupPermissionInfo permission : permissions) {
            doDelete("/api/groupPermission/" + permission.getId())
                    .andExpect(status().isOk());
        }
    }

    private void awaitAccountDeletionRequests(UserId userId, int count) {
        Awaitility.await().atMost(30, TimeUnit.SECONDS)
                .until(() -> findAccountDeletionRequests(userId).size() == count);
    }

    private List<Notification> findAccountDeletionRequests(UserId userId) {
        return findNotifications(userId).stream()
                .filter(notification -> notification.getType() == NotificationType.ACCOUNT_DELETION_REQUEST)
                .toList();
    }

    private List<Notification> findNotifications(UserId userId) {
        return notificationDao.findByDeliveryMethodAndRecipientIdAndPageLink(tenantId, NotificationDeliveryMethod.WEB, userId, new PageLink(10)).getData();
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
