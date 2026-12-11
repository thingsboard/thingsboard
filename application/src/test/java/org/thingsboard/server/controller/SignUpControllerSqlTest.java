// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.AdminSettings;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.CustomerInfo;
import org.thingsboard.server.common.data.Dashboard;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.EntityInfo;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.domain.Domain;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.DashboardId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.menu.CMAssigneeType;
import org.thingsboard.server.common.data.menu.CMScope;
import org.thingsboard.server.common.data.menu.CustomMenu;
import org.thingsboard.server.common.data.mobile.app.MobileApp;
import org.thingsboard.server.common.data.mobile.app.MobileAppStatus;
import org.thingsboard.server.common.data.mobile.bundle.MobileAppBundle;
import org.thingsboard.server.common.data.notification.Notification;
import org.thingsboard.server.common.data.notification.NotificationDeliveryMethod;
import org.thingsboard.server.common.data.notification.NotificationType;
import org.thingsboard.server.common.data.oauth2.PlatformType;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.permission.GroupPermission;
import org.thingsboard.server.common.data.permission.GroupPermissionInfo;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.role.RoleType;
import org.thingsboard.server.common.data.legal.AcceptedLegalDocument;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalConsentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.LegalDocumentsInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.SignUpLegalDocumentUpdate;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.model.JwtPair;
import org.thingsboard.server.common.data.security.UserCredentials;
import org.thingsboard.server.common.data.selfregistration.DefaultDashboardParams;
import org.thingsboard.server.common.data.selfregistration.HomeDashboardParams;
import org.thingsboard.server.common.data.selfregistration.MobileRedirectParams;
import org.thingsboard.server.common.data.selfregistration.MobileSelfRegistrationParams;
import org.thingsboard.server.common.data.selfregistration.SignUpField;
import org.thingsboard.server.common.data.selfregistration.SignUpFieldId;
import org.thingsboard.server.common.data.selfregistration.V2CaptchaParams;
import org.thingsboard.server.common.data.selfregistration.WebSelfRegistrationParams;
import org.thingsboard.server.common.data.signup.SignUpRequest;
import org.thingsboard.server.common.data.signup.SignUpResult;
import org.thingsboard.server.common.data.wl.WhiteLabelingType;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.dao.grouppermission.GroupPermissionService;
import org.thingsboard.server.dao.menu.CustomMenuDao;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.dao.settings.AdminSettingsService;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.dao.legal.LegalConsentService;
import org.thingsboard.server.dao.legal.LegalDocumentsService;
import org.thingsboard.server.dao.user.UserService;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.service.entitiy.TbLogEntityActionService;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

@DaoSqlTest
public class SignUpControllerSqlTest extends AbstractControllerTest {

    public static final String RECAPTCHA_DUMMY_RESPONSE =
            "03AGdBq25eKTPJzWYaCnIx7JLlcQIEIZHX8IMiXbWb39HnZPMb8fE61JxA_xA-UAcPZhFvWJo00-VukIJXky" +
                    "_Fp6vPUseVA0564BBUKJuRU-jA591Wx46ZDUXqvWtsXpzgSSv5cOXFgaOpkM0pGa9Azw8CaPjVZN0Z13PKsvKogtSpess" +
                    "-n_-OMbVo0tkjGfiy34ih5Uf1l6LhbxVR7NYfzKqZPD2qRM25jcRNugQbxmFpemAaREcjkOmL3tr23EyRVWgDsv032DqiaI" +
                    "IcCoNT3zUoqjfDo1m-yL3kwtO4-WqEOoP2oO353-pqjMYMPaYpjjQJXxHL4qJC1xky4ANAI_th6GtsHwnfLw_sWDHlPgb" +
                    "-IEW8wcD-zZW5TBpagv7p0V08ebdqxCkvb-7p4QrgNXQA_psw4SEHIg";

    public static final String CUSTOMER_TEST_EMAIL = "signup-customer@thingsboard.org";
    public static final String CUSTOMER_TITLE_PREFIX = "Prefix-";
    public static final String CONFIGURED_BASE_URL = "https://configured.example.com";
    public static final String OTHER_HOST = "other.example.com";
    private static List<UUID> idsToRemove = new ArrayList<>();

    private EntityGroup customerGroup;
    private CustomMenu customMenu;

    @MockitoSpyBean
    protected TbLogEntityActionService logEntityActionService;

    @Autowired
    protected UserService userService;

    @Autowired
    private CustomMenuDao customMenuDao;

    @Autowired
    protected CustomerService customerService;

    @Autowired
    protected TenantService tenantService;

    @Autowired
    protected EntityGroupService entityGroupService;

    @Autowired
    protected AdminSettingsService adminSettingsService;

    @Autowired
    protected WhiteLabelingService whiteLabelingService;

    @Autowired
    private GroupPermissionService groupPermissionService;

    @Autowired
    private LegalDocumentsService legalDocumentsService;

    @Autowired
    private LegalConsentService legalConsentService;

    @Before
    public void beforeTest() throws Exception {
        loginTenantAdmin();

        customMenu = new CustomMenu();
        customMenu.setName(RandomStringUtils.randomAlphabetic(10));
        customMenu.setScope(CMScope.CUSTOMER);
        customMenu.setAssigneeType(CMAssigneeType.CUSTOMERS);

        customMenu = doPost("/api/customMenu", customMenu, CustomMenu.class);
        idsToRemove.add(customMenu.getUuidId());

        EntityGroup entityGroup = new EntityGroup();
        entityGroup.setName("Test customer group");
        entityGroup.setType(EntityType.CUSTOMER);
        customerGroup = doPost("/api/entityGroup", entityGroup, EntityGroup.class);

    }

    @After
    public void afterTest() throws Exception {
        legalDocumentsService.deleteSettings(TenantId.SYS_TENANT_ID, null);
        loginSysAdmin();
        whiteLabelingService.deleteAllTenantWhiteLabeling(tenantId);

        customMenuDao.removeAllByIds(idsToRemove);
        idsToRemove = new ArrayList<>();
    }

    @Test
    public void testSelfRegisterUser() throws Exception {
        createWebSelfRegistrationSettings();
        List<Customer> customers = customerService.findCustomersByTenantId(tenantId, new PageLink(10)).getData();

        SignUpRequest signUpRequest = createWebSignUpRequest(CUSTOMER_TEST_EMAIL);
        doSignUp(signUpRequest);

        List<Customer> customersAfterSignUp = customerService.findCustomersByTenantId(tenantId, new PageLink(10)).getData();
        assertThat(customersAfterSignUp.size()).isEqualTo(customers.size() + 1);
        Customer createdCustomer = customersAfterSignUp.stream().filter(customer -> customer.getName().equals(CUSTOMER_TEST_EMAIL)).findAny()
                .orElseThrow(() -> new RuntimeException("Customer was not found"));

        assertThat(createdCustomer.getEmail()).isEqualTo(CUSTOMER_TEST_EMAIL);
        assertThat(createdCustomer.getName()).isEqualTo(CUSTOMER_TEST_EMAIL);

        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        assertThat(user).isNotNull();
        assertThat(user.getEmail()).isEqualTo(CUSTOMER_TEST_EMAIL);

        removeCreatedUser(user);
    }

    @Test
    public void testSelfRegisterUserCreatesNewGroupPermissions() throws Exception {
        EntityGroup userGroup = new EntityGroup();
        userGroup.setType(EntityType.USER);
        userGroup.setName("Existing permission users");
        userGroup = doPost("/api/entityGroup", userGroup, EntityGroup.class);
        Role role = new Role();
        role.setName("Existing permission role");
        role.setType(RoleType.GENERIC);
        role = doPost("/api/role", role, Role.class);
        GroupPermission existingPermission = new GroupPermission();
        existingPermission.setUserGroupId(userGroup.getId());
        existingPermission.setRoleId(role.getId());
        existingPermission = doPost("/api/groupPermission", existingPermission, GroupPermission.class);

        GroupPermission selfRegistrationPermission = new GroupPermission(existingPermission);
        createWebSelfRegistrationSettings(List.of(selfRegistrationPermission));
        String email = "signup-permissions@thingsboard.org";
        doSignUp(createWebSignUpRequest(email));

        GroupPermission storedPermission = doGet("/api/groupPermission/" + existingPermission.getUuidId(), GroupPermission.class);
        assertThat(storedPermission.getUserGroupId()).isEqualTo(userGroup.getId());

        User user = userService.findUserByEmail(tenantId, email);
        EntityGroup selfRegistrationGroup = entityGroupService.findEntityGroupByTypeAndName(tenantId, user.getCustomerId(), EntityType.USER,
                "Self Registration Users").orElseThrow();
        List<GroupPermissionInfo> selfRegistrationPermissions = doGetTyped("/api/userGroup/" + selfRegistrationGroup.getUuidId() + "/groupPermissions",
                new TypeReference<>() {});
        assertThat(selfRegistrationPermissions).hasSize(1);
        assertThat(selfRegistrationPermissions.get(0).getId()).isNotEqualTo(existingPermission.getId());
        assertThat(selfRegistrationPermissions.get(0).getRoleId()).isEqualTo(role.getId());

        removeCreatedUser(user);
    }

    @Test
    public void testSelfRegisterUserFromMobileApp() throws Exception {
        String appSecret = StringUtils.randomAlphanumeric(24);
        String mobilePkgName = "my.test.android.app";
        DashboardId homeDashboardId = createDashboard();
        DashboardId defaultDashboardId = createDashboard();
        createMobileSelfRegistrationSettings(mobilePkgName, appSecret, PlatformType.ANDROID, homeDashboardId, defaultDashboardId);

        List<Customer> customers = customerService.findCustomersByTenantId(tenantId, new PageLink(10)).getData();

        SignUpRequest signUpRequest = createMobileSignUpRequest(CUSTOMER_TEST_EMAIL, mobilePkgName, appSecret, PlatformType.ANDROID);
        doSignUp(signUpRequest);

        List<Customer> customersAfterSignUp = customerService.findCustomersByTenantId(tenantId, new PageLink(10)).getData();
        assertThat(customersAfterSignUp.size()).isEqualTo(customers.size() + 1);
        Customer createdCustomer = customersAfterSignUp.stream().filter(customer -> customer.getName().equals(CUSTOMER_TITLE_PREFIX + CUSTOMER_TEST_EMAIL)).findAny()
                .orElseThrow(() -> new RuntimeException("Customer was not found"));

        assertThat(createdCustomer.getEmail()).isEqualTo(CUSTOMER_TEST_EMAIL);
        assertThat(createdCustomer.getName()).isEqualTo(CUSTOMER_TITLE_PREFIX + CUSTOMER_TEST_EMAIL);
        assertThat(createdCustomer.getAddress()).isEqualTo(signUpRequest.getFields().get(SignUpFieldId.ADDRESS));
        assertThat(createdCustomer.getAddress2()).isEqualTo(signUpRequest.getFields().get(SignUpFieldId.ADDRESS2));
        assertThat(createdCustomer.getCountry()).isEqualTo(signUpRequest.getFields().get(SignUpFieldId.COUNTRY));
        assertThat(createdCustomer.getCity()).isEqualTo(signUpRequest.getFields().get(SignUpFieldId.CITY));
        assertThat(createdCustomer.getState()).isEqualTo(signUpRequest.getFields().get(SignUpFieldId.STATE));
        assertThat(createdCustomer.getPhone()).isEqualTo(signUpRequest.getFields().get(SignUpFieldId.PHONE));
        assertThat(createdCustomer.getCustomMenuId()).isEqualTo(customMenu.getId());

        CustomerInfo customerInfoById = customerService.findCustomerInfoById(tenantId, createdCustomer.getId());
        assertThat(customerInfoById.getGroups()).containsExactly(new EntityInfo(customerGroup.getId(), customerGroup.getName()));

        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        assertThat(user).isNotNull();
        assertThat(user.getEmail()).isEqualTo(CUSTOMER_TEST_EMAIL);
        assertThat(user.getAdditionalInfo().get("homeDashboardId").textValue()).isEqualTo(homeDashboardId.getId().toString());
        assertThat(user.getAdditionalInfo().get("defaultDashboardId").textValue()).isEqualTo(defaultDashboardId.getId().toString());

        removeCreatedUser(user);
    }

    @Test
    public void testActivationByEmailCodeStoresPolicyAcceptanceTimestamps() throws Exception {
        createWebSelfRegistrationSettings();
        doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));
        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        String activateToken = userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken();

        doPost("/api/noauth/activateByEmailCode", JsonNode.class, "emailCode", activateToken);

        User activatedUser = userService.findUserById(tenantId, user.getId());
        assertPrivacyPolicyAccepted(activatedUser);
        assertTermsOfUseAccepted(activatedUser);

        removeCreatedUser(activatedUser);
    }

    @Test
    public void testActivationByEmailCodeFromMobileAppSendsWorkingMobileLoginLink() throws Exception {
        String appSecret = StringUtils.randomAlphanumeric(24);
        String mobilePkgName = "my.test.android.login." + RandomStringUtils.randomAlphabetic(6).toLowerCase();
        createMobileSelfRegistrationSettings(mobilePkgName, appSecret, PlatformType.ANDROID, createDashboard(), createDashboard());
        doSignUp(createMobileSignUpRequest(CUSTOMER_TEST_EMAIL, mobilePkgName, appSecret, PlatformType.ANDROID));
        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        String activateToken = userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken();

        doPost("/api/noauth/activateByEmailCode", JsonNode.class,
                "emailCode", activateToken, "pkgName", mobilePkgName, "platform", PlatformType.ANDROID.name());

        ArgumentCaptor<String> loginUrlCaptor = ArgumentCaptor.forClass(String.class);
        verify(mailService).sendAccountActivatedEmail(any(), loginUrlCaptor.capture(), eq(CUSTOMER_TEST_EMAIL));
        String loginUrl = loginUrlCaptor.getValue();
        assertThat(loginUrl).contains("pkgName=" + mobilePkgName).contains("platform=ANDROID");

        String loginPathAndQuery = loginUrl.substring(loginUrl.indexOf("/api/noauth/login"));
        doGet(loginPathAndQuery)
                .andExpect(status().isPermanentRedirect())
                .andExpect(header().string(HttpHeaders.LOCATION, "scheme://test/login"));

        int statusWithoutPlatform = doGet("/api/noauth/login?pkgName=" + mobilePkgName).andReturn().getResponse().getStatus();
        assertThat(statusWithoutPlatform).isNotEqualTo(HttpStatus.PERMANENT_REDIRECT.value());

        removeCreatedUser(userService.findUserById(tenantId, user.getId()));
    }

    @Test
    public void testSignUpRequiresLegalDocumentsAcceptance() throws Exception {
        createWebSelfRegistrationSettings();
        enableSystemLegalDocuments();

        LegalDocumentsInfo documents = doGet("/api/noauth/selfRegistration/legalDocuments", LegalDocumentsInfo.class);
        assertThat(documents.isActive()).isTrue();
        assertThat(documents.getDocuments()).extracting("key").containsExactly(TERMS_OF_USE, PRIVACY_POLICY);
        assertThat(documents.getDocuments()).extracting("source").containsOnlyNulls();
        LegalDocumentInfo terms = doGet("/api/noauth/selfRegistration/legalDocuments/" + TERMS_OF_USE, LegalDocumentInfo.class);
        assertThat(terms.getText()).contains("platform terms").doesNotContain("${appTitle}");
        doGet("/api/noauth/selfRegistration/legalDocuments/d_unknown000000000").andExpect(status().isNotFound());

        SignUpRequest signUpRequest = createWebSignUpRequest(CUSTOMER_TEST_EMAIL);
        doPost("/api/noauth/signup", signUpRequest).andExpect(status().isBadRequest());
        signUpRequest.setAcceptedLegalDocuments(documents.getDocuments().stream()
                .map(document -> new AcceptedLegalDocument(document.getKey(), null, document.getRevision() + 1, document.getHash())).toList());
        doPost("/api/noauth/signup", signUpRequest).andExpect(status().isConflict());
        assertThat(userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL)).isNull();

        signUpRequest.setAcceptedLegalDocuments(documents.getDocuments().stream()
                .map(document -> new AcceptedLegalDocument(document.getKey(), null, document.getRevision(), document.getHash())).toList());
        doSignUp(signUpRequest);

        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        Map<String, LegalConsentEntry> consent = legalConsentService.findConsent(tenantId, user.getId());
        assertThat(consent).containsOnlyKeys(TERMS_OF_USE, PRIVACY_POLICY);
        assertThat(consent.values()).allSatisfy(entry -> assertThat(entry.getCurrent().getChannel()).isEqualTo(LegalConsentChannel.SIGNUP));

        String activateToken = userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken();
        JwtPair tokenPair = doPost("/api/noauth/activateByEmailCode", JwtPair.class, "emailCode", activateToken);
        assertThat(tokenPair.getScope()).isNull();
        assertThat(tokenPair.getRefreshToken()).isNotNull();

        removeCreatedUser(userService.findUserById(tenantId, user.getId()));
    }

    @Test
    public void testWebSignUpCustomerKeepsSignUpVersionWithoutAcceptingAgain() throws Exception {
        createWebSelfRegistrationSettings();
        enableSystemLegalDocuments();
        legalDocumentsService.saveSignUpDocuments(tenantId, List.of(signUpTerms()), null);
        String signUpSource = "SIGN_UP_" + tenantId.getId();

        LegalDocumentsInfo documents = doGet("/api/noauth/selfRegistration/legalDocuments", LegalDocumentsInfo.class);
        LegalDocumentInfo terms = doGet("/api/noauth/selfRegistration/legalDocuments/" + TERMS_OF_USE, LegalDocumentInfo.class);
        assertThat(terms.getText()).contains("sign-up terms");

        SignUpRequest signUpRequest = createWebSignUpRequest(CUSTOMER_TEST_EMAIL);
        signUpRequest.setAcceptedLegalDocuments(documents.getDocuments().stream()
                .map(document -> new AcceptedLegalDocument(document.getKey(), null, document.getRevision(), document.getHash())).toList());
        doSignUp(signUpRequest);

        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        Map<String, LegalConsentEntry> consent = legalConsentService.findConsent(tenantId, user.getId());
        assertThat(consent.get(TERMS_OF_USE).getCurrent().getSource()).isEqualTo(signUpSource);
        assertThat(consent.get(PRIVACY_POLICY).getCurrent().getSource()).isEqualTo("SYSTEM");

        String activateToken = userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken();
        JwtPair tokenPair = doPost("/api/noauth/activateByEmailCode", JwtPair.class, "emailCode", activateToken);
        assertThat(tokenPair.getScope()).isNull();
        assertThat(tokenPair.getRefreshToken()).isNotNull();

        removeCreatedUser(userService.findUserById(tenantId, user.getId()));
    }

    @Test
    public void testMobileSignUpWithoutLegalDocumentsAcceptsThemOnActivation() throws Exception {
        String appSecret = StringUtils.randomAlphanumeric(24);
        String mobilePkgName = "my.test.android.legal." + RandomStringUtils.randomAlphabetic(6).toLowerCase();
        createMobileSelfRegistrationSettings(mobilePkgName, appSecret, PlatformType.ANDROID, createDashboard(), createDashboard());
        enableSystemLegalDocuments();
        legalDocumentsService.saveSignUpDocuments(tenantId, List.of(signUpTerms()), null);

        doSignUp(createMobileSignUpRequest(CUSTOMER_TEST_EMAIL, mobilePkgName, appSecret, PlatformType.ANDROID));
        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        assertThat(legalConsentService.findConsent(tenantId, user.getId())).isEmpty();
        // the web sign-up version is not shown in the app, so its customers accept the tenant's Legal documents
        assertThat(legalConsentService.findPendingDocuments(user)).extracting("source").containsOnly("SYSTEM");

        String activateToken = userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken();
        JwtPair tokenPair = doPost("/api/noauth/activateByEmailCode", JwtPair.class,
                "emailCode", activateToken, "pkgName", mobilePkgName, "platform", PlatformType.ANDROID.name());
        assertThat(tokenPair.getScope()).isEqualTo(Authority.LEGAL_ACCEPTANCE_TOKEN);
        assertThat(tokenPair.getRefreshToken()).isNull();

        removeCreatedUser(userService.findUserById(tenantId, user.getId()));
    }

    @Test
    public void testAcceptPrivacyPolicyStoresAcceptanceTimestamp() {
        doPost("/api/signup/acceptPrivacyPolicy", JsonNode.class);

        User user = userService.findUserById(tenantId, tenantAdminUserId);
        assertPrivacyPolicyAccepted(user);
    }

    @Test
    public void testAcceptTermsOfUseStoresAcceptanceTimestamp() {
        doPost("/api/signup/acceptTermsOfUse", JsonNode.class);

        User user = userService.findUserById(tenantId, tenantAdminUserId);
        assertTermsOfUseAccepted(user);
    }

    @Test
    public void testSelfRegistrationCreateMessageInRuleChain() throws Exception {
        createWebSelfRegistrationSettings();
        var signUpRequest = createWebSignUpRequest(CUSTOMER_TEST_EMAIL);
        doSignUp(signUpRequest);

        var user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        var customer = customerService.findCustomerById(tenantId, user.getCustomerId());
        var entityGroup = entityGroupService.findOrCreateUserGroup(
                tenantId, customer.getId(), "Self Registration Users", "Autogenerated Self Registration group"
        );

        Assert.assertNotNull(user);
        Assert.assertEquals(CUSTOMER_TEST_EMAIL, user.getEmail());

        verify(logEntityActionService, times(1)).logEntityAction(
                eq(tenantId),
                eq(customer.getId()),
                eq(customer),
                eq(customer.getId()),
                eq(ActionType.ADDED),
                eq(null)
        );
        verify(logEntityActionService, times(1)).logEntityAction(
                eq(tenantId),
                eq(user.getId()),
                argThat(o -> {
                    if (!(o instanceof User)) return false;
                    User u = (User) o;
                    return u.getId().equals(user.getId()) && u.getEmail().equals(user.getEmail());
                }),
                eq(customer.getId()),
                eq(ActionType.ADDED),
                eq(null)
        );
        verify(logEntityActionService, times(1)).logEntityAction(
                eq(tenantId),
                eq(user.getId()),
                argThat(o -> {
                    if (!(o instanceof User)) return false;
                    User u = (User) o;
                    return u.getId().equals(user.getId()) && u.getEmail().equals(user.getEmail());
                }),
                eq(customer.getId()),
                eq(ActionType.ADDED_TO_ENTITY_GROUP),
                eq(null),
                eq(entityGroup.toString()),
                eq(entityGroup.getName())
        );

        removeCreatedUser(user);
    }

    @Test
    public void testSelfRegisterUserSkipsPermissionForGroupOfOtherTenant() throws Exception {
        loginDifferentTenant();
        EntityGroup otherTenantGroup = new EntityGroup();
        otherTenantGroup.setName("Other Tenant Device Group");
        otherTenantGroup.setType(EntityType.DEVICE);
        otherTenantGroup = doPost("/api/entityGroup", otherTenantGroup, EntityGroup.class);

        loginTenantAdmin();
        Role role = new Role();
        role.setName("Self Registration Group Role");
        role.setType(RoleType.GROUP);
        role.setPermissions(JacksonUtil.toJsonNode("[\"READ\"]"));
        role = doPost("/api/role", role, Role.class);
        GroupPermission permission = new GroupPermission();
        permission.setRoleId(role.getId());
        permission.setEntityGroupId(otherTenantGroup.getId());
        createWebSelfRegistrationSettings(List.of(permission));

        doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));

        assertThat(groupPermissionService.findGroupPermissionByTenantIdAndRoleId(tenantId, role.getId(), new PageLink(10)).getData()).isEmpty();
        removeCreatedUser(userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL));
    }

    @Test
    public void testResendEmailActivationForPendingSignUpUser() throws Exception {
        createWebSelfRegistrationSettings();
        doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));

        Mockito.clearInvocations(mailService);
        doPost("/api/noauth/resendEmailActivation?email=" + CUSTOMER_TEST_EMAIL).andExpect(status().isOk());

        verify(mailService, times(1)).sendActivationEmail(eq(tenantId), anyString(), anyLong(), eq(CUSTOMER_TEST_EMAIL));

        removeCreatedUser(userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL));
    }

    @Test
    public void testResendEmailActivationSendsNothingForUserOfOtherTenant() throws Exception {
        createWebSelfRegistrationSettings();
        createDifferentTenant();

        User otherUser = new User();
        otherUser.setAuthority(Authority.TENANT_ADMIN);
        otherUser.setTenantId(differentTenantId);
        otherUser.setEmail("other.tenant.user@thingsboard.org");
        otherUser = doPost("/api/user?sendActivationMail=false", otherUser, User.class);

        UserCredentials credentials = userService.findUserCredentialsByUserId(differentTenantId, otherUser.getId());
        credentials.setPassword("abcdef123");
        credentials = userService.saveUserCredentials(differentTenantId, credentials);

        Mockito.clearInvocations(mailService);
        doPost("/api/noauth/resendEmailActivation?email=" + otherUser.getEmail()).andExpect(status().isBadRequest());

        verify(mailService, never()).sendActivationEmail(any(), anyString(), anyLong(), anyString());
        UserCredentials credentialsAfter = userService.findUserCredentialsByUserId(differentTenantId, otherUser.getId());
        assertThat(credentialsAfter.getActivateToken()).isEqualTo(credentials.getActivateToken());
        assertThat(credentialsAfter.getActivateTokenExpTime()).isEqualTo(credentials.getActivateTokenExpTime());

        deleteDifferentTenant();
    }

    @Test
    public void testResendEmailActivationSendsNothingForDisabledActivatedUser() throws Exception {
        createWebSelfRegistrationSettings();
        doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));

        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        UserCredentials credentials = userService.findUserCredentialsByUserId(tenantId, user.getId());
        userService.activateUserCredentials(tenantId, credentials.getActivateToken(), credentials.getPassword());
        userService.setUserCredentialsEnabled(tenantId, user.getId(), false);

        Mockito.clearInvocations(mailService);
        doPost("/api/noauth/resendEmailActivation?email=" + CUSTOMER_TEST_EMAIL).andExpect(status().isBadRequest());

        verify(mailService, never()).sendActivationEmail(any(), anyString(), anyLong(), anyString());
        assertThat(userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken()).isNull();

        removeCreatedUser(user);
    }

    @Test
    public void testActivationEmailLinkUsesConfiguredBaseUrl() throws Exception {
        createWebSelfRegistrationSettings();
        AdminSettings generalSettings = setGeneralBaseUrl(CONFIGURED_BASE_URL);
        try {
            Mockito.clearInvocations(mailService);
            doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));

            assertThat(captureActivationLink()).startsWith(CONFIGURED_BASE_URL + "/api/noauth/activateEmail?emailCode=");
        } finally {
            adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, generalSettings);
        }
        removeCreatedUser(userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL));
    }

    @Test
    public void testActivationEmailLinkUsesRequestBaseUrlWhenGeneralBaseUrlIsMissing() throws Exception {
        createWebSelfRegistrationSettings();
        AdminSettings generalSettings = setGeneralBaseUrl(null);
        try {
            Mockito.clearInvocations(mailService);
            doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));

            assertThat(captureActivationLink()).startsWith("http://localhost:80/api/noauth/activateEmail?emailCode=");
        } finally {
            adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, generalSettings);
        }
        removeCreatedUser(userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL));
    }

    @Test
    public void testResendActivationEmailLinkUsesConfiguredBaseUrl() throws Exception {
        String appSecret = StringUtils.randomAlphanumeric(24);
        String mobilePkgName = "my.test.android.app";
        createMobileSelfRegistrationSettings(mobilePkgName, appSecret, PlatformType.ANDROID, createDashboard(), createDashboard());
        AdminSettings generalSettings = setGeneralBaseUrl(CONFIGURED_BASE_URL);
        try {
            doSignUp(createMobileSignUpRequest(CUSTOMER_TEST_EMAIL, mobilePkgName, appSecret, PlatformType.ANDROID));

            Mockito.clearInvocations(mailService);
            mockMvc.perform(post("/api/noauth/resendEmailActivation")
                            .param("email", CUSTOMER_TEST_EMAIL)
                            .param("pkgName", mobilePkgName)
                            .param("platform", PlatformType.ANDROID.name())
                            .header("Host", OTHER_HOST))
                    .andExpect(status().isOk());

            assertThat(captureActivationLink()).startsWith(CONFIGURED_BASE_URL + "/api/noauth/activateEmail?emailCode=");
        } finally {
            adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, generalSettings);
        }
        removeCreatedUser(userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL));
    }

    @Test
    public void testAccountActivatedEmailLinkUsesConfiguredBaseUrl() throws Exception {
        createWebSelfRegistrationSettings();
        AdminSettings generalSettings = setGeneralBaseUrl(CONFIGURED_BASE_URL);
        User user;
        try {
            doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));
            user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
            String activateToken = userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken();

            Mockito.clearInvocations(mailService);
            doPost("/api/noauth/activateByEmailCode?emailCode=" + activateToken).andExpect(status().isOk());

            verify(mailService, times(1)).sendAccountActivatedEmail(eq(tenantId), eq(CONFIGURED_BASE_URL + "/login"), eq(CUSTOMER_TEST_EMAIL));
        } finally {
            adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, generalSettings);
        }
        removeCreatedUser(user);
    }

    @Test
    public void testActivationEmailLinkUsesHttpSchemeForNonHttpForwardedProto() throws Exception {
        createWebSelfRegistrationSettings();

        Mockito.clearInvocations(mailService);
        mockMvc.perform(post("/api/noauth/signup")
                        .contentType(contentType)
                        .content(json(createWebSignUpRequest(CUSTOMER_TEST_EMAIL)))
                        .header("X-Forwarded-Proto", "ftp"))
                .andExpect(status().isOk());

        URI activationLink = URI.create(captureActivationLink());
        assertThat(activationLink.getScheme()).isEqualTo("http");
        assertThat(activationLink.getHost()).isEqualTo("localhost");

        removeCreatedUser(userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL));
    }

    @Test
    public void testActivationByEmailCodeOnOtherTenantSettingsIsRejected() throws Exception {
        createWebSelfRegistrationSettings();
        doSignUp(createWebSignUpRequest(CUSTOMER_TEST_EMAIL));
        User user = userService.findUserByEmail(tenantId, CUSTOMER_TEST_EMAIL);
        String activateToken = userService.findUserCredentialsByUserId(tenantId, user.getId()).getActivateToken();

        createDifferentTenant();
        createWebSelfRegistrationParams(OTHER_HOST, Collections.emptyList());

        mockMvc.perform(post("/api/noauth/activateByEmailCode")
                        .param("emailCode", activateToken)
                        .header("Host", OTHER_HOST))
                .andExpect(status().isBadRequest());

        assertThat(userService.findUserCredentialsByUserId(tenantId, user.getId()).isEnabled()).isFalse();

        deleteDifferentTenant();
        removeCreatedUser(user);
    }

    @Test
    public void testSaveSelfRegistrationParamsWithDomainOfOtherTenantIsForbidden() throws Exception {
        String domainName = "signup-other-tenant.example.com";
        Domain savedDomain = doPost("/api/domain", constructDomain(domainName), Domain.class);

        loginDifferentTenant();
        WebSelfRegistrationParams selfRegistrationParams = new WebSelfRegistrationParams();
        selfRegistrationParams.setTitle("Please sign up");
        selfRegistrationParams.setPrivacyPolicy("Privacy policy");
        selfRegistrationParams.setTermsOfUse("Terms of use");
        selfRegistrationParams.setDomainId(savedDomain.getId());
        selfRegistrationParams.setPermissions(Collections.emptyList());

        doPost("/api/selfRegistration/selfRegistrationParams", selfRegistrationParams)
                .andExpect(status().isForbidden());

        assertThat(whiteLabelingService.findWhiteLabelingByDomainAndType(domainName, WhiteLabelingType.SELF_REGISTRATION)).isNull();
        assertThat(whiteLabelingService.findWhiteLabelingByDomainAndType(domainName, WhiteLabelingType.PRIVACY_POLICY)).isNull();
        assertThat(whiteLabelingService.findWhiteLabelingByDomainAndType(domainName, WhiteLabelingType.TERMS_OF_USE)).isNull();
    }

    protected SignUpRequest createWebSignUpRequest(String email) {
        var signUpRequest = new SignUpRequest();
        signUpRequest.setFields(Map.of(SignUpFieldId.EMAIL, email,
                SignUpFieldId.FIRST_NAME, "John",
                SignUpFieldId.LAST_NAME, "Gilmore",
                SignUpFieldId.PASSWORD, "abcdef123"));
        signUpRequest.setRecaptchaResponse(RECAPTCHA_DUMMY_RESPONSE);
        return signUpRequest;
    }

    private void assertPrivacyPolicyAccepted(User user) {
        assertThat(user.isPrivacyPolicyAccepted()).isTrue();
        assertAcceptedTsIsPositive(user, DataConstants.PRIVACY_POLICY_ACCEPTED_TS);
    }

    private void assertTermsOfUseAccepted(User user) {
        assertThat(user.isTermsOfUseAccepted()).isTrue();
        assertAcceptedTsIsPositive(user, DataConstants.TERMS_OF_USE_ACCEPTED_TS);
    }

    private void assertAcceptedTsIsPositive(User user, String acceptedTsKey) {
        JsonNode acceptedTs = user.getAdditionalInfo().path(acceptedTsKey);
        assertThat(acceptedTs.isNumber()).isTrue();
        assertThat(acceptedTs.asLong()).isPositive();
    }

    protected SignUpRequest createMobileSignUpRequest(String email, String pkgName, String appSecret, PlatformType platformType) {
        var signUpRequest = new SignUpRequest();
        signUpRequest.setFields(Map.of(SignUpFieldId.EMAIL, email,
                SignUpFieldId.FIRST_NAME, "John",
                SignUpFieldId.LAST_NAME, "Gilmore",
                SignUpFieldId.PASSWORD, "abcdef123",
                SignUpFieldId.COUNTRY, "Ukraine",
                SignUpFieldId.STATE, "Kyiv",
                SignUpFieldId.PHONE, "5555555555",
                SignUpFieldId.ADDRESS, "test address",
                SignUpFieldId.ADDRESS2, "test address2",
                SignUpFieldId.CITY, "Kyiv"));
        signUpRequest.setRecaptchaResponse(RECAPTCHA_DUMMY_RESPONSE);
        signUpRequest.setPkgName(pkgName);
        signUpRequest.setAppSecret(appSecret);
        signUpRequest.setPlatform(platformType);
        return signUpRequest;
    }

    protected void doSignUp(SignUpRequest signUpRequest) throws Exception {
        var result = doPostWithTypedResponse(
                "/api/noauth/signup", signUpRequest,
                new TypeReference<SignUpResult>() {
                }
        );
        Assert.assertEquals("Error while doing SignUp", SignUpResult.SUCCESS, result);

        Notification notification = await().atMost(TIMEOUT, TimeUnit.SECONDS).until(() -> {
            return getMyNotifications(true, 10).stream()
                    .filter(n -> n.getType() == NotificationType.USER_REGISTERED)
                    .findFirst().orElse(null);
        }, Objects::nonNull);
        assertThat(notification.getText()).isEqualTo("User %s was registered", signUpRequest.getFields().get(SignUpFieldId.EMAIL));
        doDelete("/api/notification/" + notification.getUuidId());
    }

    private void removeCreatedUser(User user) {
        userService.deleteUser(tenantId, user);
        var found = userService.findUserByEmail(tenantId, user.getEmail());
        Assert.assertNull("Expected that created user is deleted but one found!", found);
    }

    private String captureActivationLink() throws Exception {
        ArgumentCaptor<String> activationLink = ArgumentCaptor.forClass(String.class);
        verify(mailService, times(1)).sendActivationEmail(eq(tenantId), activationLink.capture(), anyLong(), eq(CUSTOMER_TEST_EMAIL));
        return activationLink.getValue();
    }

    private AdminSettings setGeneralBaseUrl(String baseUrl) {
        AdminSettings generalSettings = adminSettingsService.findAdminSettingsByKey(TenantId.SYS_TENANT_ID, "general");
        AdminSettings updatedSettings = new AdminSettings(generalSettings);
        ObjectNode jsonValue = generalSettings.getJsonValue().deepCopy();
        if (baseUrl != null) {
            jsonValue.put("baseUrl", baseUrl);
        } else {
            jsonValue.remove("baseUrl");
        }
        jsonValue.put("prohibitDifferentUrl", true);
        updatedSettings.setJsonValue(jsonValue);
        adminSettingsService.saveAdminSettings(TenantId.SYS_TENANT_ID, updatedSettings);
        return generalSettings;
    }

    private void enableSystemLegalDocuments() {
        LegalDocumentsUpdateRequest request = new LegalDocumentsUpdateRequest();
        request.setDocuments(List.of(legalDocument(TERMS_OF_USE, "<p>${appTitle} platform terms</p>"),
                legalDocument(PRIVACY_POLICY, "<p>${appTitle} platform privacy</p>")));
        legalDocumentsService.saveSettings(TenantId.SYS_TENANT_ID, null, request, null);
    }

    private static SignUpLegalDocumentUpdate signUpTerms() {
        SignUpLegalDocumentUpdate update = new SignUpLegalDocumentUpdate();
        update.setKey(TERMS_OF_USE);
        update.setText("<p>${appTitle} sign-up terms</p>");
        return update;
    }

    private static LegalDocumentUpdate legalDocument(String key, String text) {
        LegalDocumentUpdate document = new LegalDocumentUpdate();
        document.setKey(key);
        document.setText(text);
        document.setEnabled(true);
        return document;
    }

    private void createWebSelfRegistrationSettings() {
        createWebSelfRegistrationSettings(Collections.emptyList());
    }

    private void createWebSelfRegistrationSettings(List<GroupPermission> permissions) {
        createWebSelfRegistrationParams("localhost", permissions);
        createNotificationTemplate(NotificationType.USER_ACTIVATED, "User activated", "User ${userEmail} was activated", NotificationDeliveryMethod.WEB);
        createNotificationTemplate(NotificationType.USER_REGISTERED, "User registered", "User ${userEmail} was registered", NotificationDeliveryMethod.WEB);
    }

    private void createWebSelfRegistrationParams(String domainName, List<GroupPermission> permissions) {
        Domain domain = constructDomain(domainName);
        Domain savedDomain = doPost("/api/domain", domain, Domain.class);

        WebSelfRegistrationParams selfRegistrationParams = new WebSelfRegistrationParams();
        selfRegistrationParams.setTitle("Please sign up");
        V2CaptchaParams captcha = new V2CaptchaParams();
        captcha.setSiteKey("6LeIxAcTAAAAAJcZVRqyHh71UMIEGNQ_MXjiZKhI");
        captcha.setSecretKey("6LeIxAcTAAAAAGG-vFI1TnRWxMZNFuojJ4WifJWe");
        selfRegistrationParams.setCaptcha(captcha);
        selfRegistrationParams.setShowTermsOfUse(true);
        selfRegistrationParams.setShowPrivacyPolicy(true);
        selfRegistrationParams.setDomainId(savedDomain.getId());
        selfRegistrationParams.setNotificationRecipient(createNotificationTarget(currentUserId).getId());
        selfRegistrationParams.setPermissions(permissions);

        doPost("/api/selfRegistration/selfRegistrationParams",
                selfRegistrationParams, JsonNode.class);
    }

    private void createMobileSelfRegistrationSettings(String mobilePkgName, String appSecret, PlatformType platformType,
                                                      DashboardId homeDashboardId, DashboardId defaultDashboardId) {
        MobileApp mobileApp = validMobileApp(mobilePkgName, appSecret, platformType);
        mobileApp = doPost("/api/mobile/app", mobileApp, MobileApp.class);

        MobileAppBundle mobileAppBundle = new MobileAppBundle();
        mobileAppBundle.setTitle("Test bundle");
        if (platformType.equals(PlatformType.ANDROID)) {
            mobileAppBundle.setAndroidAppId(mobileApp.getId());
        } else {
            mobileAppBundle.setIosAppId(mobileApp.getId());
        }

        MobileSelfRegistrationParams selfRegistrationParams = createMobileSelfRegistrationParams(homeDashboardId, defaultDashboardId);
        mobileAppBundle.setSelfRegistrationParams(selfRegistrationParams);
        MobileAppBundle createdMobileAppBundle = doPost("/api/mobile/bundle", mobileAppBundle, MobileAppBundle.class);

        createNotificationTemplate(NotificationType.USER_ACTIVATED, "User activated", "User ${userEmail} was activated", NotificationDeliveryMethod.WEB);
        createNotificationTemplate(NotificationType.USER_REGISTERED, "User registered", "User ${userEmail} was registered", NotificationDeliveryMethod.WEB);
    }

    private MobileSelfRegistrationParams createMobileSelfRegistrationParams(DashboardId homeDashboardId, DashboardId defaultDashboardId) {
        MobileSelfRegistrationParams selfRegistrationParams = new MobileSelfRegistrationParams();
        selfRegistrationParams.setTitle("Please sign up");
        V2CaptchaParams captcha = new V2CaptchaParams();
        captcha.setSecretKey("6LeIxAcTAAAAAGG-vFI1TnRWxMZNFuojJ4WifJWe");
        captcha.setSiteKey("6LeIxAcTAAAAAJcZVRqyHh71UMIEGNQ_MXjiZKhI");
        captcha.setLogActionName("sign_up");

        DefaultDashboardParams defaultDashboardParams = new DefaultDashboardParams();
        defaultDashboardParams.setId(defaultDashboardId.toString());
        defaultDashboardParams.setFullscreen(true);

        HomeDashboardParams homeDashboardParams = new HomeDashboardParams();
        homeDashboardParams.setId(homeDashboardId.toString());
        homeDashboardParams.setHideToolbar(true);

        selfRegistrationParams.setCaptcha(captcha);
        selfRegistrationParams.setShowPrivacyPolicy(true);
        selfRegistrationParams.setShowTermsOfUse(true);
        selfRegistrationParams.setEnabled(true);
        selfRegistrationParams.setNotificationRecipient(createNotificationTarget(currentUserId).getId());
        selfRegistrationParams.setTermsOfUse("My terms of use");
        selfRegistrationParams.setPrivacyPolicy("My privacy policy");
        selfRegistrationParams.setPermissions(Collections.emptyList());
        selfRegistrationParams.setCustomerTitlePrefix(CUSTOMER_TITLE_PREFIX);
        selfRegistrationParams.setCustomerGroupId(customerGroup.getId());
        selfRegistrationParams.setCustomMenuId(customMenu.getId());
        selfRegistrationParams.setHomeDashboard(homeDashboardParams);
        selfRegistrationParams.setDefaultDashboard(defaultDashboardParams);
        selfRegistrationParams.setSignUpFields(List.of(new SignUpField(SignUpFieldId.EMAIL, "email", true),
                new SignUpField(SignUpFieldId.PASSWORD, "password", true)));
        MobileRedirectParams redirect = new MobileRedirectParams();
        redirect.setHost("test");
        redirect.setScheme("scheme");
        selfRegistrationParams.setRedirect(redirect);
        selfRegistrationParams.setSignUpFields(List.of(new SignUpField(SignUpFieldId.EMAIL, "email", true)));
        return selfRegistrationParams;
    }

    private DashboardId createDashboard() {
        Dashboard dashboard = new Dashboard();
        dashboard.setTitle("Test dashboard " + RandomStringUtils.randomAlphabetic(6));
        return doPost("/api/dashboard", dashboard, Dashboard.class).getId();
    }

    private MobileApp validMobileApp(String mobileAppName, String secret, PlatformType platformType) {
        MobileApp mobileApp = new MobileApp();
        mobileApp.setStatus(MobileAppStatus.DRAFT);
        mobileApp.setPkgName(mobileAppName);
        mobileApp.setPlatformType(platformType);
        mobileApp.setAppSecret(secret);
        return mobileApp;
    }

    private Domain constructDomain(String domainName) {
        Domain domain = new Domain();
        domain.setName(domainName);
        domain.setOauth2Enabled(true);
        domain.setPropagateToEdge(true);
        return domain;
    }
}
