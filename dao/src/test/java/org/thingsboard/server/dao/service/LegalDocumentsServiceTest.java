// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.service;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;
import org.thingsboard.server.common.data.legal.SignUpLegalDocumentUpdate;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.wl.WhiteLabelingType;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.legal.LegalDocumentsService;
import org.thingsboard.server.dao.subscription.SubscriptionService;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.exception.DataValidationException;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.doReturn;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

@DaoSqlTest
public class LegalDocumentsServiceTest extends AbstractServiceTest {

    @Autowired
    LegalDocumentsService legalDocumentsService;
    @Autowired
    CustomerService customerService;
    @Autowired
    WhiteLabelingService whiteLabelingService;
    @MockitoSpyBean
    SubscriptionService subscriptionService;

    private Customer customer;
    private Customer subCustomer;

    @Before
    public void before() {
        customer = saveCustomer("Customer", null);
        subCustomer = saveCustomer("Sub-customer", customer.getId());
    }

    @After
    public void after() {
        legalDocumentsService.deleteSettings(TenantId.SYS_TENANT_ID, null);
    }

    @Test
    public void testRevisionsFollowCustomizeEditRequireAgainAndReset() {
        saveSystem(true, main(TERMS_OF_USE, "<p>v1</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        LegalDocumentContentInfo first = content(TenantId.SYS_TENANT_ID, null, TERMS_OF_USE);
        assertThat(first.getRevision()).isEqualTo(1);

        saveSystem(true, main(TERMS_OF_USE, "<p>v1 typo fixed</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        LegalDocumentContentInfo edited = content(TenantId.SYS_TENANT_ID, null, TERMS_OF_USE);
        assertThat(edited.getRevision()).isEqualTo(1);
        assertThat(edited.getHash()).isNotEqualTo(first.getHash());

        saveSystem(true, main(TERMS_OF_USE, "<p>v1 typo fixed</p>", true), main(PRIVACY_POLICY, "<p>pp</p>", false));
        assertThat(content(TenantId.SYS_TENANT_ID, null, TERMS_OF_USE).getRevision()).isEqualTo(2);

        saveSystem(false, main(PRIVACY_POLICY, "<p>pp</p>", false));
        LegalDocumentsSettings reset = legalDocumentsService.findSettings(TenantId.SYS_TENANT_ID, null);
        assertThat(reset.getDocuments().get(TERMS_OF_USE).getContent()).isNull();
        assertThat(reset.getDocuments().get(TERMS_OF_USE).getLastRevision()).isEqualTo(2);
        assertThat(legalDocumentsService.findTexts(TenantId.SYS_TENANT_ID, null)).doesNotContainKey(TERMS_OF_USE);

        saveSystem(false, main(TERMS_OF_USE, "<p>v3</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        assertThat(content(TenantId.SYS_TENANT_ID, null, TERMS_OF_USE).getRevision()).isEqualTo(3);
    }

    @Test
    public void testTextIsSanitizedOnSave() {
        saveSystem(false, main(TERMS_OF_USE, "<p onclick=\"x()\">Hi</p><script>alert(1)</script>", false));

        assertThat(legalDocumentsService.findTexts(TenantId.SYS_TENANT_ID, null).get(TERMS_OF_USE))
                .contains("Hi").doesNotContain("onclick", "script");
    }

    @Test
    public void testDocumentNeedsTextOnlyWhileTurnedOn() {
        assertThatThrownBy(() -> save(TenantId.SYS_TENANT_ID, null, main(TERMS_OF_USE, null, false)))
                .isInstanceOf(DataValidationException.class)
                .hasMessageContaining("before turning it on");

        save(TenantId.SYS_TENANT_ID, null, off(TERMS_OF_USE, null), main(PRIVACY_POLICY, "<p>pp</p>", false));
        assertThat(legalDocumentsService.resolveForUser(user(Authority.TENANT_ADMIN, null)).getRequiredDocuments())
                .extracting(ResolvedLegalDocument::getKey).containsExactly(PRIVACY_POLICY);
    }

    @Test
    public void testOwnSetDecidesWhichDocumentsAreRequired() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        save(tenantId, null, off(TERMS_OF_USE, null), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        assertThat(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId())).getRequiredDocuments())
                .extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(PRIVACY_POLICY, "TENANT_" + tenantId.getId()));

        save(tenantId, null);
        assertThat(legalDocumentsService.findSettings(tenantId, null).usesOwnDocuments()).isTrue();
        assertThat(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId())).getRequiredDocuments()).isEmpty();
        assertThat(legalDocumentsService.resolveForUser(user(Authority.TENANT_ADMIN, null)).getRequiredDocuments()).hasSize(2);

        inherit(tenantId, null);
        assertThat(sources(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId())))).containsOnly("SYSTEM");
    }

    @Test
    public void testTurningDocumentOffAndOnKeepsItsRevision() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        save(TenantId.SYS_TENANT_ID, null, off(TERMS_OF_USE, "<p>tou</p>"), main(PRIVACY_POLICY, "<p>pp</p>", false));
        assertThat(find(legalDocumentsService.resolveForClientsOf(TenantId.SYS_TENANT_ID, null), TERMS_OF_USE).isRequired()).isFalse();
        assertThat(legalDocumentsService.resolveInheritedFor(tenantId, null).getDocuments())
                .extracting(ResolvedLegalDocument::getKey).containsExactly(PRIVACY_POLICY);

        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        ResolvedLegalDocument tou = find(legalDocumentsService.resolveForClientsOf(TenantId.SYS_TENANT_ID, null), TERMS_OF_USE);
        assertThat(tou.isRequired()).isTrue();
        assertThat(tou.getRevision()).isEqualTo(1);
    }

    @Test
    public void testOwnDocumentsStayUnusedAndKeepRevisionsWhileInheriting() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", false), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", true), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        assertThat(sources(legalDocumentsService.resolveForClientsOf(tenantId, null))).containsOnly("TENANT_" + tenantId.getId());

        inherit(tenantId, null);
        assertThat(sources(legalDocumentsService.resolveForClientsOf(tenantId, null))).containsOnly("SYSTEM");
        assertThat(content(tenantId, null, TERMS_OF_USE).getRevision()).isEqualTo(2);
        assertThat(legalDocumentsService.findTexts(tenantId, null)).containsKeys(TERMS_OF_USE, PRIVACY_POLICY);
        assertThatThrownBy(() -> {
            LegalDocumentsUpdateRequest request = new LegalDocumentsUpdateRequest();
            request.setDocuments(List.of(main(TERMS_OF_USE, "<p>x</p>", false)));
            legalDocumentsService.saveSettings(tenantId, null, request, null);
        }).isInstanceOf(DataValidationException.class);

        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", false), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), TERMS_OF_USE).getRevision()).isEqualTo(2);
    }

    @Test
    public void testOwnDocumentsAreIndependentFromLaterChangesAbove() {
        LegalDocumentUpdate tou = main(TERMS_OF_USE, "<p>tou</p>", false);
        LegalDocumentUpdate pp = main(PRIVACY_POLICY, "<p>pp</p>", false);
        saveSystem(false, tou, pp);
        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", false), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));

        saveSystem(true, tou, pp, additional(null, "AI consent", "<p>ai</p>", true));

        ResolvedLegalDocuments resolved = legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId()));
        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey).containsExactly(TERMS_OF_USE, PRIVACY_POLICY);
        assertThat(sources(resolved)).containsOnly("TENANT_" + tenantId.getId());
        assertThat(legalDocumentsService.resolveInheritedFor(tenantId, null).getDocuments()).hasSize(3);
    }

    @Test
    public void testTermsOfUseAndPrivacyPolicyTakeOptionalTitles() {
        LegalDocumentUpdate termsOfService = main(TERMS_OF_USE, "<p>tou</p>", false);
        termsOfService.setTitle(" Terms of Service ");
        saveSystem(true, termsOfService, main(PRIVACY_POLICY, "<p>pp</p>", false));
        ResolvedLegalDocuments system = legalDocumentsService.resolveForUser(user(Authority.TENANT_ADMIN, null));
        assertThat(find(system, TERMS_OF_USE).getTitle()).isEqualTo("Terms of Service");
        assertThat(find(system, PRIVACY_POLICY).getTitle()).isNull();

        save(tenantId, null, main(TERMS_OF_USE, "<p>our tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), TERMS_OF_USE).getTitle()).isNull();

        LegalDocumentUpdate serviceAgreement = main(TERMS_OF_USE, "<p>our tou</p>", false);
        serviceAgreement.setTitle("Service Agreement");
        save(tenantId, null, serviceAgreement, main(PRIVACY_POLICY, "<p>pp</p>", false));
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), TERMS_OF_USE).getTitle()).isEqualTo("Service Agreement");
        assertThat(content(tenantId, null, TERMS_OF_USE).getRevision()).isEqualTo(1);

        LegalDocumentUpdate badTitle = main(PRIVACY_POLICY, "<p>pp</p>", false);
        badTitle.setTitle("<b>Privacy</b>");
        assertThatThrownBy(() -> save(tenantId, null, main(TERMS_OF_USE, "<p>our tou</p>", false), badTitle))
                .isInstanceOf(DataValidationException.class);
    }

    @Test
    public void testAdditionalAgreementRules() {
        LegalDocumentUpdate tou = main(TERMS_OF_USE, "<p>tou</p>", false);
        LegalDocumentUpdate pp = main(PRIVACY_POLICY, "<p>pp</p>", false);
        saveSystem(true, tou, pp);

        LegalDocumentUpdate orderOnMain = main(TERMS_OF_USE, "<p>tou</p>", false);
        orderOnMain.setOrder(1);
        assertThatThrownBy(() -> save(tenantId, null, orderOnMain, pp)).isInstanceOf(DataValidationException.class);

        LegalDocumentUpdate unknown = additional("d_unknown000000000", "X", "<p>x</p>", true);
        assertThatThrownBy(() -> save(tenantId, null, tou, pp, unknown)).isInstanceOf(DataValidationException.class);

        LegalDocumentUpdate noText = additional(null, "No text", null, true);
        assertThatThrownBy(() -> save(tenantId, null, tou, pp, noText)).isInstanceOf(DataValidationException.class);

        save(tenantId, null, tou, pp, additional(null, "AI consent", "<p>ai</p>", true));
        String aiKey = additionalKeys(tenantId, null).get(0);
        assertThat(LegalDocumentsSettings.isAdditionalDocument(aiKey)).isTrue();
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, customer.getId()), aiKey).isRequired()).isTrue();

        save(tenantId, null, tou, pp, additional(aiKey, "AI consent", "<p>ai</p>", false));
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), aiKey).isRequired()).isFalse();
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, customer.getId()), aiKey).isRequired()).isFalse();
    }

    @Test
    public void testOwnAdditionalAgreementsLimit() {
        List<LegalDocumentUpdate> updates = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            updates.add(additional(null, "Doc " + i, "<p>" + i + "</p>", false));
        }
        updates.add(main(TERMS_OF_USE, "<p>tou</p>", false));
        updates.add(main(PRIVACY_POLICY, "<p>pp</p>", false));
        assertThatThrownBy(() -> save(tenantId, null, updates.toArray(new LegalDocumentUpdate[0])))
                .isInstanceOf(DataValidationException.class)
                .hasMessageContaining("10");
    }

    @Test
    public void testUsersGetDocumentsOfTheirProvider() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false),
                additional(null, "DPA", "<p>dpa</p>", true));
        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", false), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        save(tenantId, customer.getId(), main(TERMS_OF_USE, "<p>customer tou</p>", false), main(PRIVACY_POLICY, "<p>customer pp</p>", false));

        ResolvedLegalDocuments tenantAdmin = legalDocumentsService.resolveForUser(user(Authority.TENANT_ADMIN, null));
        assertThat(tenantAdmin.getRequiredDocuments()).hasSize(3).extracting(ResolvedLegalDocument::getSource).containsOnly("SYSTEM");

        ResolvedLegalDocuments customerUser = legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId()));
        assertThat(customerUser.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, "TENANT_" + tenantId.getId()),
                        tuple(PRIVACY_POLICY, "TENANT_" + tenantId.getId()));

        ResolvedLegalDocuments subCustomerUser = legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, subCustomer.getId()));
        assertThat(sources(subCustomerUser)).containsOnly("CUSTOMER_" + customer.getId().getId());

        assertThat(legalDocumentsService.resolveForUser(user(Authority.SYS_ADMIN, null)).getRequiredDocuments()).isEmpty();
    }

    @Test
    public void testLevelsWithoutWhiteLabelingAreSkipped() throws Exception {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", false), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        save(tenantId, customer.getId(), main(TERMS_OF_USE, "<p>customer tou</p>", false), main(PRIVACY_POLICY, "<p>customer pp</p>", false));
        User subCustomerUser = user(Authority.CUSTOMER_USER, subCustomer.getId());
        assertThat(sources(legalDocumentsService.resolveForUser(subCustomerUser))).containsOnly("CUSTOMER_" + customer.getId().getId());

        customer.setAdditionalInfo(JacksonUtil.newObjectNode().put("allowWhiteLabeling", false));
        customer = customerService.saveCustomer(customer);
        assertThat(sources(legalDocumentsService.resolveForUser(subCustomerUser))).containsOnly("TENANT_" + tenantId.getId());

        doReturn(false).when(subscriptionService).whiteLabelingEnabled(tenantId);
        assertThat(sources(legalDocumentsService.resolveForUser(subCustomerUser))).containsOnly("SYSTEM");
        assertThat(sources(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId())))).containsOnly("SYSTEM");
    }

    @Test
    public void testRenderedTextUsesAppTitle() {
        saveSystem(false, main(TERMS_OF_USE, "<p>${appTitle} terms</p>", false));
        ResolvedLegalDocument tou = find(legalDocumentsService.resolveForClientsOf(TenantId.SYS_TENANT_ID, null), TERMS_OF_USE);

        assertThat(legalDocumentsService.findRenderedText(tenantId, tou, "Acme")).isEqualTo("<p>Acme terms</p>");
    }

    @Test
    public void testCustomerDeletionRemovesItsDocuments() {
        save(tenantId, customer.getId(), main(TERMS_OF_USE, "<p>customer tou</p>", false), main(PRIVACY_POLICY, "<p>customer pp</p>", false));
        assertThat(whiteLabelingService.findByEntityId(tenantId, customer.getId(), WhiteLabelingType.LEGAL_DOCUMENTS)).isNotNull();

        customerService.deleteCustomer(tenantId, customer.getId());

        assertThat(whiteLabelingService.findByEntityId(tenantId, customer.getId(), WhiteLabelingType.LEGAL_DOCUMENTS)).isNull();
        assertThat(whiteLabelingService.findByEntityId(tenantId, customer.getId(), WhiteLabelingType.LEGAL_DOCUMENTS_TEXT)).isNull();
    }

    @Test
    public void testSignUpVersionRevisionsFollowCustomizeEditRequireAgainAndReset() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));

        saveSignUp(signUp(TERMS_OF_USE, "<p>sign-up v1</p><script>x</script>", false));
        LegalDocumentContentInfo first = signUpContent(TERMS_OF_USE);
        assertThat(first.getRevision()).isEqualTo(1);
        assertThat(legalDocumentsService.findSignUpTexts(tenantId)).containsEntry(TERMS_OF_USE, "<p>sign-up v1</p>");
        assertThat(legalDocumentsService.findSignUpSettings(tenantId).getDocuments()).doesNotContainKey(PRIVACY_POLICY);

        saveSignUp(signUp(TERMS_OF_USE, "<p>sign-up v1 fixed</p>", false));
        assertThat(signUpContent(TERMS_OF_USE).getRevision()).isEqualTo(1);
        saveSignUp(signUp(TERMS_OF_USE, "<p>sign-up v1 fixed</p>", true));
        assertThat(signUpContent(TERMS_OF_USE).getRevision()).isEqualTo(2);

        saveSignUp(signUp(PRIVACY_POLICY, "<p>sign-up pp</p>", false));
        assertThat(signUpContent(TERMS_OF_USE).getRevision()).isEqualTo(2);

        SignUpLegalDocumentUpdate reset = new SignUpLegalDocumentUpdate();
        reset.setKey(TERMS_OF_USE);
        reset.setReset(true);
        saveSignUp(reset);
        LegalDocumentEntry afterReset = legalDocumentsService.findSignUpSettings(tenantId).getDocuments().get(TERMS_OF_USE);
        assertThat(afterReset.getContent()).isNull();
        assertThat(afterReset.getLastRevision()).isEqualTo(2);
        assertThat(legalDocumentsService.findSignUpTexts(tenantId)).doesNotContainKey(TERMS_OF_USE).containsKey(PRIVACY_POLICY);

        saveSignUp(signUp(TERMS_OF_USE, "<p>sign-up v3</p>", false));
        assertThat(signUpContent(TERMS_OF_USE).getRevision()).isEqualTo(3);

        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", false), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        assertThat(signUpContent(TERMS_OF_USE).getRevision()).isEqualTo(3);
        assertThat(legalDocumentsService.findSignUpTexts(tenantId)).containsKeys(TERMS_OF_USE, PRIVACY_POLICY);
    }

    @Test
    public void testSignUpVersionRules() {
        assertThatThrownBy(() -> saveSignUp(signUp("d_dpa0000000000000", "<p>x</p>", false)))
                .isInstanceOf(DataValidationException.class);
        assertThatThrownBy(() -> saveSignUp(signUp(TERMS_OF_USE, " ", false)))
                .isInstanceOf(DataValidationException.class);
        assertThatThrownBy(() -> legalDocumentsService.saveSignUpDocuments(TenantId.SYS_TENANT_ID, List.of(signUp(TERMS_OF_USE, "<p>x</p>", false)), null))
                .isInstanceOf(DataValidationException.class);
    }

    @Test
    public void testSignUpVersionWithoutTitleTakesTitleOfLegalDocumentsVersion() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        LegalDocumentUpdate serviceAgreement = main(TERMS_OF_USE, "<p>tenant tou</p>", false);
        serviceAgreement.setTitle("Service Agreement");
        save(tenantId, null, serviceAgreement, main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        SignUpLegalDocumentUpdate signUpTerms = signUp(TERMS_OF_USE, "<p>sign-up terms</p>", false);
        signUpTerms.setTitle(" ");
        saveSignUp(signUpTerms);
        assertThat(signUpContent(TERMS_OF_USE).getTitle()).isNull();
        assertThat(find(legalDocumentsService.resolveForSignUp(tenantId), TERMS_OF_USE).getTitle()).isEqualTo("Service Agreement");

        serviceAgreement.setTitle("Customer Agreement");
        save(tenantId, null, serviceAgreement, main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        assertThat(find(legalDocumentsService.resolveForSignUp(tenantId), TERMS_OF_USE).getTitle()).isEqualTo("Customer Agreement");
    }

    @Test
    public void testCustomersCreatedBySignUpGetSignUpVersion() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));
        save(tenantId, null, main(TERMS_OF_USE, "<p>tenant tou</p>", false), main(PRIVACY_POLICY, "<p>tenant pp</p>", false));
        saveSignUp(signUp(TERMS_OF_USE, "<p>${appTitle} sign-up terms</p>", false));
        Customer other = saveCustomer("Other", null);
        legalDocumentsService.markSignUpCustomer(tenantId, customer.getId());
        String signUpSource = "SIGN_UP_" + tenantId.getId();
        String tenantSource = "TENANT_" + tenantId.getId();

        assertThat(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId())).getRequiredDocuments())
                .extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, signUpSource), tuple(PRIVACY_POLICY, tenantSource));
        assertThat(find(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, subCustomer.getId())), TERMS_OF_USE).getSource())
                .isEqualTo(signUpSource);
        assertThat(find(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, other.getId())), TERMS_OF_USE).getSource())
                .isEqualTo(tenantSource);

        ResolvedLegalDocument signUpTerms = find(legalDocumentsService.resolveForSignUp(tenantId), TERMS_OF_USE);
        assertThat(signUpTerms.getSource()).isEqualTo(signUpSource);
        assertThat(legalDocumentsService.findRenderedText(tenantId, signUpTerms, "Acme")).isEqualTo("<p>Acme sign-up terms</p>");
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), TERMS_OF_USE).getSource()).isEqualTo(tenantSource);

        inherit(tenantId, null);
        assertThat(legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId())).getRequiredDocuments())
                .extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, signUpSource), tuple(PRIVACY_POLICY, "SYSTEM"));

        customerService.deleteCustomer(tenantId, customer.getId());
        assertThat(whiteLabelingService.findByEntityId(tenantId, customer.getId(), WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP)).isNull();
    }

    private Customer saveCustomer(String title, CustomerId parentId) {
        Customer c = new Customer();
        c.setTenantId(tenantId);
        c.setTitle(title);
        if (parentId != null) {
            c.setParentCustomerId(parentId);
        }
        return customerService.saveCustomer(c);
    }

    private User user(Authority authority, CustomerId customerId) {
        User user = new User();
        user.setTenantId(authority == Authority.SYS_ADMIN ? TenantId.SYS_TENANT_ID : tenantId);
        user.setCustomerId(customerId);
        user.setAuthority(authority);
        return user;
    }

    // enabled turns the system Terms of Use and Privacy Policy on or off
    private void saveSystem(boolean enabled, LegalDocumentUpdate... updates) {
        for (LegalDocumentUpdate update : updates) {
            if (LegalDocumentsSettings.isMainDocument(update.getKey())) {
                update.setEnabled(enabled);
            }
        }
        save(TenantId.SYS_TENANT_ID, null, updates);
    }

    private void save(TenantId tenantId, CustomerId customerId, LegalDocumentUpdate... updates) {
        LegalDocumentsUpdateRequest request = new LegalDocumentsUpdateRequest();
        request.setUseInherited(false);
        request.setDocuments(new ArrayList<>(List.of(updates)));
        legalDocumentsService.saveSettings(tenantId, customerId, request, null);
    }

    private void inherit(TenantId tenantId, CustomerId customerId) {
        LegalDocumentsUpdateRequest request = new LegalDocumentsUpdateRequest();
        request.setUseInherited(true);
        legalDocumentsService.saveSettings(tenantId, customerId, request, null);
    }

    private static LegalDocumentUpdate main(String key, String text, boolean requireAgain) {
        LegalDocumentUpdate update = new LegalDocumentUpdate();
        update.setKey(key);
        update.setText(text);
        update.setRequireAgain(requireAgain);
        update.setEnabled(true);
        return update;
    }

    private static LegalDocumentUpdate off(String key, String text) {
        LegalDocumentUpdate update = main(key, text, false);
        update.setEnabled(false);
        return update;
    }

    private static LegalDocumentUpdate additional(String key, String title, String text, Boolean enabled) {
        LegalDocumentUpdate update = new LegalDocumentUpdate();
        update.setKey(key);
        update.setTitle(title);
        update.setText(text);
        update.setEnabled(enabled);
        return update;
    }

    private void saveSignUp(SignUpLegalDocumentUpdate... updates) {
        legalDocumentsService.saveSignUpDocuments(tenantId, List.of(updates), null);
    }

    private static SignUpLegalDocumentUpdate signUp(String key, String text, boolean requireAgain) {
        SignUpLegalDocumentUpdate update = new SignUpLegalDocumentUpdate();
        update.setKey(key);
        update.setText(text);
        update.setRequireAgain(requireAgain);
        return update;
    }

    private LegalDocumentContentInfo signUpContent(String key) {
        return legalDocumentsService.findSignUpSettings(tenantId).getDocuments().get(key).getContent();
    }

    private LegalDocumentContentInfo content(TenantId tenantId, CustomerId customerId, String key) {
        return legalDocumentsService.findSettings(tenantId, customerId).getDocuments().get(key).getContent();
    }

    private List<String> additionalKeys(TenantId tenantId, CustomerId customerId) {
        return legalDocumentsService.findSettings(tenantId, customerId).getDocuments().keySet().stream()
                .filter(LegalDocumentsSettings::isAdditionalDocument).toList();
    }

    private static List<String> sources(ResolvedLegalDocuments resolved) {
        return resolved.getDocuments().stream().map(ResolvedLegalDocument::getSource).toList();
    }

    private static ResolvedLegalDocument find(ResolvedLegalDocuments resolved, String key) {
        return resolved.getDocuments().stream().filter(d -> d.getKey().equals(key)).findFirst().orElseThrow();
    }

}
