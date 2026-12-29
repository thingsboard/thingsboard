// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.controller;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.audit.AuditLog;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.AcceptedLegalDocument;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalDocumentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.LegalDocumentsConfig;
import org.thingsboard.server.common.data.legal.LegalDocumentsInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.SignUpLegalDocument;
import org.thingsboard.server.common.data.legal.SignUpLegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.SignUpLegalDocumentsConfig;
import org.thingsboard.server.common.data.page.TimePageLink;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.model.JwtPair;
import org.thingsboard.server.dao.audit.AuditLogService;
import org.thingsboard.server.dao.legal.LegalDocumentsService;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.exception.ThingsboardErrorResponseHandler;
import org.thingsboard.server.service.security.auth.rest.LoginRequest;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

@DaoSqlTest
public class LegalDocumentsControllerTest extends AbstractControllerTest {

    private static final String USER_EMAIL = "legal-customer@thingsboard.org";
    private static final String USER_PASSWORD = "legal-password";

    @Autowired
    private LegalDocumentsService legalDocumentsService;
    @Autowired
    private AuditLogService auditLogService;

    private String tenantAdminToken;
    private User customerUser;

    @Before
    public void beforeEach() throws Exception {
        loginTenantAdmin();
        tenantAdminToken = token;
        User user = new User();
        user.setAuthority(Authority.CUSTOMER_USER);
        user.setTenantId(tenantId);
        user.setCustomerId(customerId);
        user.setEmail(USER_EMAIL);
        customerUser = createUser(user, USER_PASSWORD);
    }

    @After
    public void afterEach() {
        legalDocumentsService.deleteSettings(TenantId.SYS_TENANT_ID, null);
    }

    @Test
    public void testSystemAdministratorConfiguresDocuments() throws Exception {
        loginSysAdmin();
        LegalDocumentsConfig config = doPost("/api/whiteLabel/legalDocuments", enabledRequest("platform"), LegalDocumentsConfig.class);

        assertThat(config.getSettings().getDocuments().get(TERMS_OF_USE).getEnabled()).isTrue();
        assertThat(config.getTexts()).containsKeys(TERMS_OF_USE, PRIVACY_POLICY);
        assertThat(config.getInherited().isEnabled()).isFalse();

        token = tenantAdminToken;
        LegalDocumentsConfig tenantConfig = doGet("/api/whiteLabel/legalDocuments", LegalDocumentsConfig.class);
        assertThat(tenantConfig.getInherited().isEnabled()).isTrue();
        assertThat(tenantConfig.getInherited().getDocuments()).extracting("key", "source")
                .containsExactly(tuple(TERMS_OF_USE, "SYSTEM"), tuple(PRIVACY_POLICY, "SYSTEM"));

        LegalDocumentInfo inherited = doGet("/api/whiteLabel/legalDocuments/inherited/" + TERMS_OF_USE, LegalDocumentInfo.class);
        assertThat(inherited.getText()).contains("${appTitle} platform terms");
    }

    @Test
    public void testRestrictedTokenUntilDocumentsAreAccepted() throws Exception {
        enableSystemDocuments();

        JwtPair restricted = loginWithLegalAcceptanceToken(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        assertThat(restricted.getRefreshToken()).isNull();

        String message = getErrorMessage(doGet("/api/auth/user").andExpect(status().isForbidden()));
        assertThat(message).isEqualTo(ThingsboardErrorResponseHandler.LEGAL_ACCEPTANCE_REQUIRED_MESSAGE);

        LegalDocumentsInfo pending = doGet("/api/auth/legal/pending", LegalDocumentsInfo.class);
        assertThat(pending.isActive()).isTrue();
        assertThat(pending.getDocuments()).extracting("key", "source", "revision")
                .containsExactly(tuple(TERMS_OF_USE, "SYSTEM", 1), tuple(PRIVACY_POLICY, "SYSTEM", 1));

        LegalDocumentInfo terms = doGet("/api/auth/legal/pending/" + TERMS_OF_USE, LegalDocumentInfo.class);
        assertThat(terms.getText()).contains("platform terms").doesNotContain("${appTitle}");

        List<AcceptedLegalDocument> stale = List.of(accepted(pending.getDocuments().get(0), 2), accepted(pending.getDocuments().get(1), 1));
        doPost("/api/auth/legal/accept", stale).andExpect(status().isConflict());

        JwtPair full = readResponse(doPost("/api/auth/legal/accept", accepted(pending)).andExpect(status().isOk()), JwtPair.class);
        validateAndSetJwtToken(full, TENANT_ADMIN_EMAIL);
        doGet("/api/auth/user").andExpect(status().isOk());

        LegalDocumentsInfo profile = doGet("/api/user/legal/documents", LegalDocumentsInfo.class);
        assertThat(profile.getDocuments()).allSatisfy(document -> {
            assertThat(document.getAcceptance()).isNotNull();
            assertThat(document.getAcceptance().getChannel()).isEqualTo(LegalConsentChannel.WEB);
        });

        loginTenantAdmin();

        LegalDocumentsUpdateRequest requireAgain = enabledRequest("platform");
        requireAgain.getDocuments().get(0).setRequireAgain(true);
        legalDocumentsService.saveSettings(TenantId.SYS_TENANT_ID, null, requireAgain, null);

        loginWithLegalAcceptanceToken(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        assertThat(doGet("/api/auth/legal/pending", LegalDocumentsInfo.class).getDocuments()).extracting("key", "revision")
                .containsExactly(tuple(TERMS_OF_USE, 2));
    }

    @Test
    public void testAcceptanceEndpointsNeedRestrictedToken() throws Exception {
        enableSystemDocuments();

        doGet("/api/auth/legal/pending").andExpect(status().isForbidden());
        doPost("/api/auth/legal/accept", List.of()).andExpect(status().isForbidden());
    }

    @Test
    public void testAcceptWithNothingPendingReturnsFullTokens() throws Exception {
        enableSystemDocuments();
        loginWithLegalAcceptanceToken(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);
        legalDocumentsService.deleteSettings(TenantId.SYS_TENANT_ID, null);

        JwtPair full = readResponse(doPost("/api/auth/legal/accept", List.of()).andExpect(status().isOk()), JwtPair.class);

        validateAndSetJwtToken(full, TENANT_ADMIN_EMAIL);
    }

    @Test
    public void testDeclineIsAudited() throws Exception {
        enableSystemDocuments();
        loginWithLegalAcceptanceToken(TENANT_ADMIN_EMAIL, TENANT_ADMIN_PASSWORD);

        doPost("/api/auth/legal/decline").andExpect(status().isOk());

        List<AuditLog> auditLogs = await().atMost(TIMEOUT, TimeUnit.SECONDS).until(() -> auditLogService.findAuditLogsByTenantIdAndUserId(tenantId, tenantAdminUserId,
                List.of(ActionType.LEGAL_DOCUMENTS_DECLINED), new TimePageLink(10)).getData(), logs -> !logs.isEmpty());
        assertThat(auditLogs.get(0).getActionData().get("documents")).hasSize(2);
    }

    @Test
    public void testCustomerUsersAcceptTenantDocuments() throws Exception {
        doPost("/api/whiteLabel/legalDocuments", enabledRequest("tenant"), LegalDocumentsConfig.class);

        loginWithLegalAcceptanceToken(USER_EMAIL, USER_PASSWORD);
        LegalDocumentsInfo pending = doGet("/api/auth/legal/pending", LegalDocumentsInfo.class);
        assertThat(pending.getDocuments()).extracting("source").containsOnly("TENANT_" + tenantId.getId());

        doPost("/api/auth/legal/accept", accepted(pending)).andExpect(status().isOk());

        token = tenantAdminToken;
        LegalDocumentsInfo acceptance = doGet("/api/user/" + customerUser.getId() + "/legal/acceptance", LegalDocumentsInfo.class);
        assertThat(acceptance.getDocuments()).allSatisfy(document -> assertThat(document.getAcceptance()).isNotNull());
    }

    @Test
    public void testImpersonatedSessionIsNotGatedAndCantAcceptOnBehalfOfUser() throws Exception {
        enableSystemDocuments();

        JwtPair impersonated = doGet("/api/user/" + customerUser.getId() + "/token", JwtPair.class);
        validateAndSetJwtToken(impersonated, USER_EMAIL);

        doGet("/api/auth/user").andExpect(status().isOk());
        doPost("/api/signup/acceptTermsOfUse").andExpect(status().isForbidden());
        doPost("/api/signup/acceptPrivacyPolicy").andExpect(status().isForbidden());
    }

    @Test
    public void testTokenForOwnUserIsGated() throws Exception {
        enableSystemDocuments();

        JwtPair own = doGet("/api/user/" + tenantAdminUserId + "/token", JwtPair.class);

        assertThat(own.getScope()).isEqualTo(Authority.LEGAL_ACCEPTANCE_TOKEN);
        assertThat(own.getRefreshToken()).isNull();
    }

    @Test
    public void testCountAffectedUsers() throws Exception {
        long tenantClients = countAffectedUsers(null);

        CustomerId topCustomerId = createCustomer("Legal top customer", null);
        CustomerId subCustomerId = createCustomer("Legal sub-customer", topCustomerId);
        CustomerId subSubCustomerId = createCustomer("Legal sub-sub-customer", subCustomerId);
        createCustomerUser(topCustomerId, "legal-top@thingsboard.org");
        createCustomerUser(subCustomerId, "legal-sub@thingsboard.org");
        createCustomerUser(subSubCustomerId, "legal-sub-sub@thingsboard.org");

        assertThat(countAffectedUsers(null)).isEqualTo(tenantClients + 3);
        assertThat(countAffectedUsers(topCustomerId)).isEqualTo(2);
        assertThat(countAffectedUsers(subSubCustomerId)).isZero();

        loginSysAdmin();
        assertThat(countAffectedUsers(null)).isGreaterThan(tenantClients + 3);
    }

    @Test
    public void testSignUpDocumentsInactiveWithoutSelfRegistration() throws Exception {
        enableSystemDocuments();
        resetTokens();

        LegalDocumentsInfo documents = doGet("/api/noauth/selfRegistration/legalDocuments", LegalDocumentsInfo.class);

        assertThat(documents.isActive()).isFalse();
        assertThat(documents.getDocuments()).isEmpty();
    }

    @Test
    public void testTenantCustomizesSignUpVersion() throws Exception {
        login(USER_EMAIL, USER_PASSWORD);
        doGet("/api/whiteLabel/legalDocuments/signUp").andExpect(status().isForbidden());
        token = tenantAdminToken;
        enableSystemDocuments();

        SignUpLegalDocumentsConfig config = doGet("/api/whiteLabel/legalDocuments/signUp", SignUpLegalDocumentsConfig.class);
        assertThat(config.isActive()).isTrue();
        assertThat(config.getDocuments()).extracting(SignUpLegalDocument::getKey).containsExactly(TERMS_OF_USE, PRIVACY_POLICY);
        assertThat(config.getDocuments()).allSatisfy(document -> {
            assertThat(document.getDocument().getSource()).isEqualTo("SYSTEM");
            assertThat(document.getSignUp()).isNull();
        });

        SignUpLegalDocumentUpdate customize = new SignUpLegalDocumentUpdate();
        customize.setKey(TERMS_OF_USE);
        customize.setTitle("Service agreement");
        customize.setText("<p>sign-up terms</p>");
        config = doPost("/api/whiteLabel/legalDocuments/signUp", List.of(customize), SignUpLegalDocumentsConfig.class);
        assertThat(config.getDocuments().get(0).getSignUp().getRevision()).isEqualTo(1);
        assertThat(config.getDocuments().get(0).getSignUp().getTitle()).isEqualTo("Service agreement");
        assertThat(config.getDocuments().get(1).getSignUp()).isNull();

        LegalDocumentInfo signUpTerms = doGet("/api/whiteLabel/legalDocuments/signUp/" + TERMS_OF_USE + "?signUpVersion=true", LegalDocumentInfo.class);
        assertThat(signUpTerms.getText()).isEqualTo("<p>sign-up terms</p>");
        assertThat(signUpTerms.getSource()).isEqualTo("SIGN_UP_" + tenantId.getId());
        LegalDocumentInfo baseTerms = doGet("/api/whiteLabel/legalDocuments/signUp/" + TERMS_OF_USE, LegalDocumentInfo.class);
        assertThat(baseTerms.getText()).contains("platform terms");
        assertThat(doGet("/api/whiteLabel/legalDocuments", LegalDocumentsConfig.class).getTexts()).isEmpty();

        SignUpLegalDocumentUpdate reset = new SignUpLegalDocumentUpdate();
        reset.setKey(TERMS_OF_USE);
        reset.setReset(true);
        config = doPost("/api/whiteLabel/legalDocuments/signUp", List.of(reset), SignUpLegalDocumentsConfig.class);
        assertThat(config.getDocuments().get(0).getSignUp()).isNull();
        doGet("/api/whiteLabel/legalDocuments/signUp/" + TERMS_OF_USE + "?signUpVersion=true").andExpect(status().isNotFound());
    }

    private CustomerId createCustomer(String title, CustomerId parentId) {
        Customer customer = new Customer();
        customer.setTitle(title);
        customer.setTenantId(tenantId);
        customer.setParentCustomerId(parentId);
        return doPost("/api/customer", customer, Customer.class).getId();
    }

    private void createCustomerUser(CustomerId customerId, String email) throws Exception {
        User user = new User();
        user.setAuthority(Authority.CUSTOMER_USER);
        user.setTenantId(tenantId);
        user.setCustomerId(customerId);
        user.setEmail(email);
        createUser(user, USER_PASSWORD);
    }

    private long countAffectedUsers(CustomerId customerId) throws Exception {
        String customer = customerId != null ? "?customerId=" + customerId.getId() : "";
        return doGet("/api/whiteLabel/legalDocuments/affectedUsers" + customer, Long.class);
    }

    private void enableSystemDocuments() {
        legalDocumentsService.saveSettings(TenantId.SYS_TENANT_ID, null, enabledRequest("platform"), null);
    }

    private JwtPair loginWithLegalAcceptanceToken(String username, String password) throws Exception {
        resetTokens();
        JwtPair tokenPair = readResponse(doPost("/api/auth/login", new LoginRequest(username, password)).andExpect(status().isOk()), JwtPair.class);
        assertThat(tokenPair.getScope()).isEqualTo(Authority.LEGAL_ACCEPTANCE_TOKEN);
        token = tokenPair.getToken();
        return tokenPair;
    }

    private static LegalDocumentsUpdateRequest enabledRequest(String owner) {
        LegalDocumentsUpdateRequest request = new LegalDocumentsUpdateRequest();
        request.setUseInherited(false);
        request.setDocuments(List.of(document(TERMS_OF_USE, "<p>${appTitle} " + owner + " terms</p>"),
                document(PRIVACY_POLICY, "<p>${appTitle} " + owner + " privacy</p>")));
        return request;
    }

    private static LegalDocumentUpdate document(String key, String text) {
        LegalDocumentUpdate document = new LegalDocumentUpdate();
        document.setKey(key);
        document.setText(text);
        document.setEnabled(true);
        return document;
    }

    private static List<AcceptedLegalDocument> accepted(LegalDocumentsInfo pending) {
        return pending.getDocuments().stream().map(document -> accepted(document, document.getRevision())).toList();
    }

    private static AcceptedLegalDocument accepted(LegalDocumentInfo document, int revision) {
        return new AcceptedLegalDocument(document.getKey(), document.getSource(), revision, document.getHash());
    }

}
