// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentScope;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;
import org.thingsboard.server.dao.legal.LegalDocumentsResolver.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

class LegalDocumentsResolverTest {

    private static final String DPA = "d_dpa0000000000000";
    private static final String AI = "d_ai00000000000000";

    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
    private final CustomerId customerId = new CustomerId(UUID.randomUUID());
    private final CustomerId subCustomerId = new CustomerId(UUID.randomUUID());
    private final String tenantSource = "TENANT_" + tenantId.getId();
    private final String customerSource = "CUSTOMER_" + customerId.getId();

    @Test
    void nothingIsRequiredWhileNoLevelIsEnabled() {
        ResolvedLegalDocuments resolved = resolve(system(withMainDocuments(settings(false))));

        assertThat(resolved.isEnabled()).isFalse();
        assertThat(resolved.getRequiredDocuments()).isEmpty();
        assertThat(keys(resolved.getDocuments())).containsExactly(TERMS_OF_USE, PRIVACY_POLICY);
    }

    @Test
    void tenantAdminsAcceptSystemDocuments() {
        ResolvedLegalDocuments resolved = resolve(system(withMainDocuments(settings(true))));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, "SYSTEM"), tuple(PRIVACY_POLICY, "SYSTEM"));
    }

    @Test
    void tenantTextReplacesSystemTextForItsCustomers() {
        LegalDocumentsSettings tenant = settings(null);
        tenant.getDocuments().put(TERMS_OF_USE, entry(content(null, 1)));

        ResolvedLegalDocuments resolved = resolve(system(withMainDocuments(settings(true))), tenant(tenant));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, tenantSource), tuple(PRIVACY_POLICY, "SYSTEM"));
    }

    @Test
    void tenantWithoutWhiteLabelingFallsBackToSystemDocuments() {
        ResolvedLegalDocuments resolved = resolve(system(withMainDocuments(settings(true))), tenant(null));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getSource).containsOnly("SYSTEM");
    }

    @Test
    void lowerLevelCanEnableButNotDisable() {
        LegalDocumentsSettings tenantEnabling = withMainDocuments(settings(true));
        assertThat(resolve(system(settings(false)), tenant(tenantEnabling)).getRequiredDocuments()).hasSize(2);

        LegalDocumentsSettings tenantSilent = settings(null);
        assertThat(resolve(system(withMainDocuments(settings(true))), tenant(tenantSilent)).getRequiredDocuments()).hasSize(2);
    }

    @Test
    void mainDocumentWithoutTextIsNotRequired() {
        LegalDocumentsSettings system = settings(true);
        system.getDocuments().put(TERMS_OF_USE, entry(content(null, 1)));

        ResolvedLegalDocuments resolved = resolve(system(system));

        assertThat(keys(resolved.getRequiredDocuments())).containsExactly(TERMS_OF_USE);
    }

    @Test
    void directSystemAgreementReachesTenantAdminsOnly() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        system.getDocuments().put(DPA, additional(true, LegalDocumentScope.DIRECT, 1, "DPA"));

        assertThat(keys(resolve(system(system)).getRequiredDocuments())).contains(DPA);
        assertThat(keys(resolve(system(system), tenant(settings(null))).getDocuments())).doesNotContain(DPA);
        assertThat(keys(resolve(system(system), tenant(null)).getDocuments())).doesNotContain(DPA);
        assertThat(keys(resolve(system(system), tenant(null), customer(null)).getDocuments())).doesNotContain(DPA);
    }

    @Test
    void allBelowAgreementReachesEveryLevelUntilSwitchedOff() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        system.getDocuments().put(AI, additional(true, LegalDocumentScope.ALL_BELOW, 1, "AI"));

        assertThat(keys(resolve(system(system), tenant(settings(null)), customer(settings(null))).getRequiredDocuments())).contains(AI);

        LegalDocumentsSettings tenantOff = settings(null);
        tenantOff.getDocuments().put(AI, switchedOff());
        assertThat(keys(resolve(system(system), tenant(tenantOff)).getDocuments())).contains(AI);
        assertThat(keys(resolve(system(system), tenant(tenantOff)).getRequiredDocuments())).doesNotContain(AI);
        assertThat(keys(resolve(system(system), tenant(tenantOff), customer(settings(null))).getDocuments())).doesNotContain(AI);
    }

    @Test
    void lowerLevelCannotEnableWhatIsDisabledAbove() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        system.getDocuments().put(AI, additional(false, LegalDocumentScope.ALL_BELOW, 1, "AI"));
        LegalDocumentsSettings tenant = settings(null);
        LegalDocumentEntry enable = new LegalDocumentEntry();
        enable.setEnabled(true);
        tenant.getDocuments().put(AI, enable);

        assertThat(keys(resolve(system(system), tenant(tenant)).getDocuments())).doesNotContain(AI);
    }

    @Test
    void overrideWithTextBecomesOwnDocumentWhenParentDisablesIt() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        system.getDocuments().put(AI, additional(false, LegalDocumentScope.ALL_BELOW, 1, "AI"));
        LegalDocumentsSettings tenant = settings(null);
        LegalDocumentEntry override = entry(content("Tenant AI", 1));
        tenant.getDocuments().put(AI, override);

        ResolvedLegalDocument doc = find(resolve(system(system), tenant(tenant)), AI);
        assertThat(doc.getDefinedBy()).isEqualTo(tenantSource);
        assertThat(doc.getScope()).isEqualTo(LegalDocumentScope.ALL_BELOW);
        assertThat(doc.isRequired()).isFalse();

        override.setEnabled(true);
        assertThat(find(resolve(system(system), tenant(tenant)), AI).isRequired()).isTrue();
    }

    @Test
    void overrideReplacesTextAndTitleOfInheritedAgreement() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        system.getDocuments().put(AI, additional(true, LegalDocumentScope.ALL_BELOW, 1, "AI"));
        LegalDocumentsSettings tenant = settings(null);
        tenant.getDocuments().put(AI, entry(content("Our AI terms", 4)));

        ResolvedLegalDocument doc = find(resolve(system(system), tenant(tenant)), AI);

        assertThat(doc.getSource()).isEqualTo(tenantSource);
        assertThat(doc.getDefinedBy()).isEqualTo("SYSTEM");
        assertThat(doc.getTitle()).isEqualTo("Our AI terms");
        assertThat(doc.getRevision()).isEqualTo(4);
        assertThat(doc.isRequired()).isTrue();
    }

    @Test
    void switchOffOfDirectParentDocumentIsDormant() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        LegalDocumentsSettings tenant = settings(null);
        tenant.getDocuments().put(DPA, additional(true, LegalDocumentScope.DIRECT, 1, "Tenant DPA"));
        LegalDocumentsSettings customer = settings(null);
        customer.getDocuments().put(DPA, switchedOff());

        assertThat(keys(resolve(system(system), tenant(tenant)).getRequiredDocuments())).contains(DPA);
        assertThat(keys(resolve(system(system), tenant(tenant), customer(customer)).getDocuments())).doesNotContain(DPA);

        tenant.getDocuments().get(DPA).setScope(LegalDocumentScope.ALL_BELOW);
        assertThat(keys(resolve(system(system), tenant(tenant), customer(customer)).getRequiredDocuments())).doesNotContain(DPA);
    }

    @Test
    void directTenantAgreementSkipsSubCustomersEvenWhenParentHasNoWhiteLabeling() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        LegalDocumentsSettings tenant = settings(null);
        tenant.getDocuments().put(DPA, additional(true, LegalDocumentScope.DIRECT, 1, "Tenant DPA"));

        assertThat(keys(resolve(system(system), tenant(tenant), customer(null)).getDocuments())).doesNotContain(DPA);
    }

    @Test
    void customerDocumentsApplyToItsSubCustomers() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        LegalDocumentsSettings customer = settings(null);
        customer.getDocuments().put(PRIVACY_POLICY, entry(content(null, 2)));

        ResolvedLegalDocuments resolved = resolve(system(system), tenant(settings(null)), customer(customer));

        assertThat(find(resolved, PRIVACY_POLICY).getSource()).isEqualTo(customerSource);
        assertThat(find(resolved, TERMS_OF_USE).getSource()).isEqualTo("SYSTEM");
    }

    @Test
    void documentsAreOrderedMainFirstThenTopDownByOrder() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        system.getDocuments().put("d_sys2000000000000", additional(true, LegalDocumentScope.ALL_BELOW, 2, "S2"));
        system.getDocuments().put("d_sys1000000000000", additional(true, LegalDocumentScope.ALL_BELOW, 1, "S1"));
        LegalDocumentsSettings tenant = settings(null);
        tenant.getDocuments().put("d_ten1000000000000", additional(true, LegalDocumentScope.DIRECT, 0, "T1"));

        assertThat(keys(resolve(system(system), tenant(tenant)).getRequiredDocuments()))
                .containsExactly(TERMS_OF_USE, PRIVACY_POLICY, "d_sys1000000000000", "d_sys2000000000000", "d_ten1000000000000");
    }

    @Test
    void atMostTwentyAdditionalAgreementsAreResolved() {
        LegalDocumentsSettings system = withMainDocuments(settings(true));
        for (int i = 0; i < 25; i++) {
            system.getDocuments().put(String.format("d_%016d", i), additional(true, LegalDocumentScope.DIRECT, i, "Doc " + i));
        }

        assertThat(resolve(system(system)).getRequiredDocuments()).hasSize(2 + LegalDocumentsResolver.MAX_ADDITIONAL_DOCUMENTS);
    }

    private ResolvedLegalDocuments resolve(Level... levels) {
        return LegalDocumentsResolver.resolve(new ArrayList<>(List.of(levels)));
    }

    private Level system(LegalDocumentsSettings settings) {
        return new Level(TenantId.SYS_TENANT_ID, null, settings);
    }

    private Level tenant(LegalDocumentsSettings settings) {
        return new Level(tenantId, null, settings);
    }

    private Level customer(LegalDocumentsSettings settings) {
        return new Level(tenantId, customerId, settings);
    }

    private static LegalDocumentsSettings settings(Boolean enabled) {
        LegalDocumentsSettings settings = new LegalDocumentsSettings();
        settings.setEnabled(enabled);
        return settings;
    }

    private static LegalDocumentsSettings withMainDocuments(LegalDocumentsSettings settings) {
        settings.getDocuments().put(TERMS_OF_USE, entry(content(null, 1)));
        settings.getDocuments().put(PRIVACY_POLICY, entry(content(null, 1)));
        return settings;
    }

    private static LegalDocumentEntry entry(LegalDocumentContentInfo content) {
        LegalDocumentEntry entry = new LegalDocumentEntry();
        entry.setContent(content);
        entry.setLastRevision(content.getRevision());
        return entry;
    }

    private static LegalDocumentEntry additional(boolean enabled, LegalDocumentScope scope, int order, String title) {
        LegalDocumentEntry entry = entry(content(title, 1));
        entry.setEnabled(enabled);
        entry.setScope(scope);
        entry.setOrder(order);
        return entry;
    }

    private static LegalDocumentEntry switchedOff() {
        LegalDocumentEntry entry = new LegalDocumentEntry();
        entry.setEnabled(false);
        return entry;
    }

    private static LegalDocumentContentInfo content(String title, int revision) {
        return new LegalDocumentContentInfo(title, revision, "sha256:" + revision, 0L, null);
    }

    private static ResolvedLegalDocument find(ResolvedLegalDocuments resolved, String key) {
        return resolved.getDocuments().stream().filter(d -> d.getKey().equals(key)).findFirst().orElseThrow();
    }

    private static List<String> keys(List<ResolvedLegalDocument> documents) {
        return documents.stream().map(ResolvedLegalDocument::getKey).toList();
    }

}
