// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.service;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentScope;
import org.thingsboard.server.common.data.legal.LegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.wl.WhiteLabelingType;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.legal.LegalDocumentsService;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.exception.DataValidationException;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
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
    public void testEnablingRequiresTermsOfUseAndPrivacyPolicyText() {
        assertThatThrownBy(() -> saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false)))
                .isInstanceOf(DataValidationException.class)
                .hasMessageContaining("Terms of Use and Privacy Policy");
    }

    @Test
    public void testTenantInheritsSystemTextsWhenEnabling() {
        saveSystem(false, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false));

        save(tenantId, null, true);

        ResolvedLegalDocuments resolved = legalDocumentsService.resolveForClientsOf(tenantId, null);
        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getSource).containsOnly("SYSTEM");
    }

    @Test
    public void testTermsOfUseAndPrivacyPolicyTakeOptionalTitles() {
        LegalDocumentUpdate termsOfService = main(TERMS_OF_USE, "<p>tou</p>", false);
        termsOfService.setTitle(" Terms of Service ");
        saveSystem(true, termsOfService, main(PRIVACY_POLICY, "<p>pp</p>", false));
        ResolvedLegalDocuments system = legalDocumentsService.resolveForUser(user(Authority.TENANT_ADMIN, null));
        assertThat(find(system, TERMS_OF_USE).getTitle()).isEqualTo("Terms of Service");
        assertThat(find(system, PRIVACY_POLICY).getTitle()).isNull();

        save(tenantId, null, true, main(TERMS_OF_USE, "<p>our tou</p>", false));
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), TERMS_OF_USE).getTitle()).isEqualTo("Terms of Service");

        LegalDocumentUpdate serviceAgreement = main(TERMS_OF_USE, "<p>our tou</p>", false);
        serviceAgreement.setTitle("Service Agreement");
        save(tenantId, null, true, serviceAgreement);
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), TERMS_OF_USE).getTitle()).isEqualTo("Service Agreement");
        assertThat(content(tenantId, null, TERMS_OF_USE).getRevision()).isEqualTo(1);

        LegalDocumentUpdate badTitle = main(PRIVACY_POLICY, "<p>pp</p>", false);
        badTitle.setTitle("<b>Privacy</b>");
        assertThatThrownBy(() -> save(tenantId, null, true, badTitle)).isInstanceOf(DataValidationException.class);
    }

    @Test
    public void testAdditionalAgreementRules() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false),
                additional(null, "AI consent", "<p>ai</p>", true, LegalDocumentScope.ALL_BELOW));
        String aiKey = additionalKeys(TenantId.SYS_TENANT_ID, null).get(0);
        assertThat(LegalDocumentsSettings.isAdditionalDocument(aiKey)).isTrue();

        LegalDocumentUpdate scopeOnOverride = additional(aiKey, null, null, false, LegalDocumentScope.DIRECT);
        assertThatThrownBy(() -> save(tenantId, null, false, scopeOnOverride)).isInstanceOf(DataValidationException.class);

        LegalDocumentUpdate unknown = additional("d_unknown000000000", "X", "<p>x</p>", true, null);
        assertThatThrownBy(() -> save(tenantId, null, false, unknown)).isInstanceOf(DataValidationException.class);

        LegalDocumentUpdate noText = additional(null, "No text", null, true, null);
        assertThatThrownBy(() -> save(tenantId, null, false, noText)).isInstanceOf(DataValidationException.class);

        save(tenantId, null, false, additional(aiKey, null, null, false, null));
        assertThat(find(legalDocumentsService.resolveForClientsOf(tenantId, null), aiKey).isRequired()).isFalse();
        assertThat(legalDocumentsService.resolveForClientsOf(tenantId, customer.getId()).getDocuments())
                .extracting(ResolvedLegalDocument::getKey).doesNotContain(aiKey);

        save(tenantId, null, false, additional(aiKey, null, "<p>our ai</p>", null, null));
        ResolvedLegalDocument overridden = find(legalDocumentsService.resolveForClientsOf(tenantId, null), aiKey);
        assertThat(overridden.isRequired()).isTrue();
        assertThat(overridden.getTitle()).isEqualTo("AI consent");
        assertThat(overridden.getSource()).isEqualTo("TENANT_" + tenantId.getId());
    }

    @Test
    public void testSwitchOffStaysDormantWhileParentAgreementIsDirect() {
        LegalDocumentUpdate tou = main(TERMS_OF_USE, "<p>tou</p>", false);
        LegalDocumentUpdate pp = main(PRIVACY_POLICY, "<p>pp</p>", false);
        saveSystem(true, tou, pp, additional(null, "AI consent", "<p>ai</p>", true, LegalDocumentScope.ALL_BELOW));
        String aiKey = additionalKeys(TenantId.SYS_TENANT_ID, null).get(0);
        save(tenantId, null, false, additional(aiKey, null, null, false, null));

        saveSystem(true, tou, pp, additional(aiKey, "AI consent", "<p>ai</p>", true, LegalDocumentScope.DIRECT));
        save(tenantId, null, false);
        saveSystem(true, tou, pp, additional(aiKey, "AI consent", "<p>ai</p>", true, LegalDocumentScope.ALL_BELOW));

        assertThat(legalDocumentsService.resolveForClientsOf(tenantId, customer.getId()).getDocuments())
                .extracting(ResolvedLegalDocument::getKey).doesNotContain(aiKey);
    }

    @Test
    public void testOwnAdditionalAgreementsLimit() {
        List<LegalDocumentUpdate> updates = new ArrayList<>();
        for (int i = 0; i < 11; i++) {
            updates.add(additional(null, "Doc " + i, "<p>" + i + "</p>", false, null));
        }
        assertThatThrownBy(() -> save(tenantId, null, false, updates.toArray(new LegalDocumentUpdate[0])))
                .isInstanceOf(DataValidationException.class)
                .hasMessageContaining("10");
    }

    @Test
    public void testUsersGetDocumentsOfTheirProvider() {
        saveSystem(true, main(TERMS_OF_USE, "<p>tou</p>", false), main(PRIVACY_POLICY, "<p>pp</p>", false),
                additional(null, "DPA", "<p>dpa</p>", true, LegalDocumentScope.DIRECT));
        save(tenantId, null, false, main(TERMS_OF_USE, "<p>tenant tou</p>", false));
        save(tenantId, customer.getId(), false, main(PRIVACY_POLICY, "<p>customer pp</p>", false));

        ResolvedLegalDocuments tenantAdmin = legalDocumentsService.resolveForUser(user(Authority.TENANT_ADMIN, null));
        assertThat(tenantAdmin.getRequiredDocuments()).hasSize(3).extracting(ResolvedLegalDocument::getSource).containsOnly("SYSTEM");

        ResolvedLegalDocuments customerUser = legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, customer.getId()));
        assertThat(customerUser.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, "TENANT_" + tenantId.getId()),
                        tuple(PRIVACY_POLICY, "SYSTEM"));

        ResolvedLegalDocuments subCustomerUser = legalDocumentsService.resolveForUser(user(Authority.CUSTOMER_USER, subCustomer.getId()));
        assertThat(find(subCustomerUser, PRIVACY_POLICY).getSource()).isEqualTo("CUSTOMER_" + customer.getId().getId());

        assertThat(legalDocumentsService.resolveForUser(user(Authority.SYS_ADMIN, null)).getRequiredDocuments()).isEmpty();
    }

    @Test
    public void testRenderedTextUsesAppTitle() {
        saveSystem(false, main(TERMS_OF_USE, "<p>${appTitle} terms</p>", false));
        ResolvedLegalDocument tou = find(legalDocumentsService.resolveForClientsOf(TenantId.SYS_TENANT_ID, null), TERMS_OF_USE);

        assertThat(legalDocumentsService.findRenderedText(tenantId, tou, "Acme")).isEqualTo("<p>Acme terms</p>");
    }

    @Test
    public void testCustomerDeletionRemovesItsDocuments() {
        save(tenantId, customer.getId(), false, main(TERMS_OF_USE, "<p>customer tou</p>", false));
        assertThat(whiteLabelingService.findByEntityId(tenantId, customer.getId(), WhiteLabelingType.LEGAL_DOCUMENTS)).isNotNull();

        customerService.deleteCustomer(tenantId, customer.getId());

        assertThat(whiteLabelingService.findByEntityId(tenantId, customer.getId(), WhiteLabelingType.LEGAL_DOCUMENTS)).isNull();
        assertThat(whiteLabelingService.findByEntityId(tenantId, customer.getId(), WhiteLabelingType.LEGAL_DOCUMENTS_TEXT)).isNull();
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

    private void saveSystem(boolean enabled, LegalDocumentUpdate... updates) {
        save(TenantId.SYS_TENANT_ID, null, enabled, updates);
    }

    private void save(TenantId tenantId, CustomerId customerId, boolean enabled, LegalDocumentUpdate... updates) {
        LegalDocumentsUpdateRequest request = new LegalDocumentsUpdateRequest();
        request.setEnabled(enabled);
        request.setDocuments(new ArrayList<>(List.of(updates)));
        legalDocumentsService.saveSettings(tenantId, customerId, request, null);
    }

    private static LegalDocumentUpdate main(String key, String text, boolean requireAgain) {
        LegalDocumentUpdate update = new LegalDocumentUpdate();
        update.setKey(key);
        update.setText(text);
        update.setRequireAgain(requireAgain);
        return update;
    }

    private static LegalDocumentUpdate additional(String key, String title, String text, Boolean enabled, LegalDocumentScope scope) {
        LegalDocumentUpdate update = new LegalDocumentUpdate();
        update.setKey(key);
        update.setTitle(title);
        update.setText(text);
        update.setEnabled(enabled);
        update.setScope(scope);
        return update;
    }

    private LegalDocumentContentInfo content(TenantId tenantId, CustomerId customerId, String key) {
        return legalDocumentsService.findSettings(tenantId, customerId).getDocuments().get(key).getContent();
    }

    private List<String> additionalKeys(TenantId tenantId, CustomerId customerId) {
        return legalDocumentsService.findSettings(tenantId, customerId).getDocuments().keySet().stream()
                .filter(LegalDocumentsSettings::isAdditionalDocument).toList();
    }

    private static ResolvedLegalDocument find(ResolvedLegalDocuments resolved, String key) {
        return resolved.getDocuments().stream().filter(d -> d.getKey().equals(key)).findFirst().orElseThrow();
    }

}
