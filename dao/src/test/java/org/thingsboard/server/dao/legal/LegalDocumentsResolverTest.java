// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;
import org.thingsboard.server.dao.legal.LegalDocumentsResolver.Level;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
    private final String tenantSource = "TENANT_" + tenantId.getId();
    private final String customerSource = "CUSTOMER_" + customerId.getId();

    @Test
    void nothingIsRequiredWhileDocumentsAreOff() {
        ResolvedLegalDocuments resolved = resolve(system(mainDocuments(false)));

        assertThat(resolved.isEnabled()).isFalse();
        assertThat(resolved.getRequiredDocuments()).isEmpty();
        assertThat(keys(resolved.getDocuments())).containsExactly(TERMS_OF_USE, PRIVACY_POLICY);
    }

    @Test
    void tenantAdminsAcceptSystemDocuments() {
        ResolvedLegalDocuments resolved = resolve(system(mainDocuments(true)));

        assertThat(resolved.isEnabled()).isTrue();
        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, "SYSTEM"), tuple(PRIVACY_POLICY, "SYSTEM"));
    }

    @Test
    void tenantWithOwnDocumentsReplacesAllSystemDocumentsForItsCustomers() {
        LegalDocumentsSettings system = mainDocuments(true);
        system.getDocuments().put(AI, additional(true, 1, "AI"));

        ResolvedLegalDocuments resolved = resolve(system(system), tenant(own(mainDocuments(true))));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, tenantSource), tuple(PRIVACY_POLICY, tenantSource));
    }

    @Test
    void inheritingTenantKeepsItsOwnDocumentsUnused() {
        ResolvedLegalDocuments resolved = resolve(system(mainDocuments(false)), tenant(mainDocuments(true)));

        assertThat(resolved.isEnabled()).isFalse();
        assertThat(resolved.getDocuments()).extracting(ResolvedLegalDocument::getSource).containsOnly("SYSTEM");
    }

    @Test
    void tenantWithoutWhiteLabelingFallsBackToSystemDocuments() {
        ResolvedLegalDocuments resolved = resolve(system(mainDocuments(true)), tenant(null));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getSource).containsOnly("SYSTEM");
    }

    @Test
    void ownSetDecidesWhichDocumentsAreRequired() {
        assertThat(resolve(system(mainDocuments(false)), tenant(own(mainDocuments(true)))).getRequiredDocuments())
                .extracting(ResolvedLegalDocument::getSource).containsOnly(tenantSource);

        LegalDocumentsSettings privacyOnly = own(mainDocuments(true));
        privacyOnly.getDocuments().get(TERMS_OF_USE).setEnabled(false);
        assertThat(keys(resolve(system(mainDocuments(true)), tenant(privacyOnly)).getRequiredDocuments())).containsExactly(PRIVACY_POLICY);

        ResolvedLegalDocuments nothing = resolve(system(mainDocuments(true)), tenant(own(settings())));
        assertThat(nothing.isEnabled()).isFalse();
        assertThat(nothing.getDocuments()).isEmpty();
    }

    @Test
    void mainDocumentWithoutTextIsNotRequired() {
        LegalDocumentsSettings system = settings();
        system.getDocuments().put(TERMS_OF_USE, mainEntry(true));
        LegalDocumentEntry privacyWithoutText = resetEntry(2);
        privacyWithoutText.setEnabled(true);
        system.getDocuments().put(PRIVACY_POLICY, privacyWithoutText);

        assertThat(keys(resolve(system(system)).getRequiredDocuments())).containsExactly(TERMS_OF_USE);
    }

    @Test
    void agreementStopsAtLevelWithOwnDocuments() {
        LegalDocumentsSettings system = mainDocuments(true);
        system.getDocuments().put(AI, additional(true, 1, "AI"));

        assertThat(keys(resolve(system(system), tenant(settings()), customer(settings())).getRequiredDocuments())).contains(AI);
        assertThat(keys(resolve(system(system), tenant(null), customer(null)).getRequiredDocuments())).contains(AI);

        LegalDocumentsSettings ownTenant = own(mainDocuments(true));
        assertThat(keys(resolve(system(system), tenant(ownTenant)).getDocuments())).doesNotContain(AI);
        assertThat(keys(resolve(system(system), tenant(ownTenant), customer(settings())).getDocuments())).doesNotContain(AI);
    }

    @Test
    void disabledAgreementIsNotRequired() {
        LegalDocumentsSettings system = mainDocuments(true);
        system.getDocuments().put(AI, additional(false, 1, "AI"));

        assertThat(keys(resolve(system(system)).getDocuments())).contains(AI);
        assertThat(keys(resolve(system(system)).getRequiredDocuments())).doesNotContain(AI);
        assertThat(find(resolve(system(system), tenant(settings())), AI).isRequired()).isFalse();
    }

    @Test
    void customerDocumentsApplyToItsSubCustomers() {
        LegalDocumentsSettings tenant = own(mainDocuments(true));
        tenant.getDocuments().put(DPA, additional(true, 1, "Tenant DPA"));

        ResolvedLegalDocuments resolved = resolve(system(mainDocuments(false)), tenant(tenant), customer(own(mainDocuments(true))));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, customerSource), tuple(PRIVACY_POLICY, customerSource));
    }

    @Test
    void additionalAgreementsFollowMainDocumentsByOrder() {
        LegalDocumentsSettings system = mainDocuments(true);
        system.getDocuments().put("d_sys2000000000000", additional(true, 2, "S2"));
        system.getDocuments().put("d_sys1000000000000", additional(true, 1, "S1"));

        assertThat(keys(resolve(system(system)).getRequiredDocuments()))
                .containsExactly(TERMS_OF_USE, PRIVACY_POLICY, "d_sys1000000000000", "d_sys2000000000000");
    }

    @Test
    void signUpVersionReplacesMainDocumentsOfInheritingTenant() {
        LegalDocumentsSettings system = mainDocuments(true);
        system.getDocuments().put(DPA, additional(true, 0, "DPA"));
        Map<String, LegalDocumentEntry> signUp = new LinkedHashMap<>();
        signUp.put(TERMS_OF_USE, entry(content("Sign-up terms", 3)));
        signUp.put(PRIVACY_POLICY, resetEntry(4));

        ResolvedLegalDocuments resolved = resolve(system(system), new Level(tenantId, null, null, signUp));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource, ResolvedLegalDocument::getRevision)
                .containsExactly(tuple(TERMS_OF_USE, "SIGN_UP_" + tenantId.getId(), 3), tuple(PRIVACY_POLICY, "SYSTEM", 1), tuple(DPA, "SYSTEM", 1));
        assertThat(find(resolved, TERMS_OF_USE).getTitle()).isEqualTo("Sign-up terms");
    }

    @Test
    void signUpVersionReplacesMainDocumentsOfTenantWithOwnDocuments() {
        Map<String, LegalDocumentEntry> signUp = Map.of(TERMS_OF_USE, entry(content(null, 3)));
        LegalDocumentsSettings tenant = mainDocuments(true);
        tenant.getDocuments().get(TERMS_OF_USE).setContent(content("Service agreement", 1));

        ResolvedLegalDocuments resolved = resolve(system(mainDocuments(true)), new Level(tenantId, null, own(tenant), signUp));

        assertThat(resolved.getRequiredDocuments()).extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getSource)
                .containsExactly(tuple(TERMS_OF_USE, "SIGN_UP_" + tenantId.getId()), tuple(PRIVACY_POLICY, tenantSource));
        assertThat(find(resolved, TERMS_OF_USE).getTitle()).isEqualTo("Service agreement");
    }

    @Test
    void signUpVersionIsIgnoredWhileItsDocumentIsOff() {
        Map<String, LegalDocumentEntry> signUp = Map.of(TERMS_OF_USE, entry(content(null, 1)));

        ResolvedLegalDocuments inheriting = resolve(system(mainDocuments(false)), new Level(tenantId, null, null, signUp));
        assertThat(inheriting.isEnabled()).isFalse();
        assertThat(inheriting.getRequiredDocuments()).isEmpty();

        LegalDocumentsSettings privacyOnly = own(mainDocuments(true));
        privacyOnly.getDocuments().get(TERMS_OF_USE).setEnabled(false);
        ResolvedLegalDocuments own = resolve(system(mainDocuments(true)), new Level(tenantId, null, privacyOnly, signUp));
        assertThat(keys(own.getRequiredDocuments())).containsExactly(PRIVACY_POLICY);
    }

    @Test
    void signUpVersionReachesSubCustomersUnlessCustomerUsesOwnDocuments() {
        Map<String, LegalDocumentEntry> signUp = Map.of(TERMS_OF_USE, entry(content(null, 5)), PRIVACY_POLICY, entry(content(null, 5)));
        Level tenant = new Level(tenantId, null, null, signUp);
        Level system = system(mainDocuments(true));

        assertThat(resolve(system, tenant, customer(settings())).getRequiredDocuments())
                .extracting(ResolvedLegalDocument::getSource).containsOnly("SIGN_UP_" + tenantId.getId());
        assertThat(resolve(system, tenant, customer(own(mainDocuments(true)))).getRequiredDocuments())
                .extracting(ResolvedLegalDocument::getSource).containsOnly(customerSource);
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

    private static LegalDocumentsSettings settings() {
        return new LegalDocumentsSettings();
    }

    private static LegalDocumentsSettings own(LegalDocumentsSettings settings) {
        settings.setUseInherited(false);
        return settings;
    }

    private static LegalDocumentsSettings mainDocuments(boolean enabled) {
        LegalDocumentsSettings settings = settings();
        settings.getDocuments().put(TERMS_OF_USE, mainEntry(enabled));
        settings.getDocuments().put(PRIVACY_POLICY, mainEntry(enabled));
        return settings;
    }

    private static LegalDocumentEntry mainEntry(boolean enabled) {
        LegalDocumentEntry entry = entry(content(null, 1));
        entry.setEnabled(enabled);
        return entry;
    }

    private static LegalDocumentEntry entry(LegalDocumentContentInfo content) {
        LegalDocumentEntry entry = new LegalDocumentEntry();
        entry.setContent(content);
        entry.setLastRevision(content.getRevision());
        return entry;
    }

    private static LegalDocumentEntry additional(boolean enabled, int order, String title) {
        LegalDocumentEntry entry = entry(content(title, 1));
        entry.setEnabled(enabled);
        entry.setOrder(order);
        return entry;
    }

    private static LegalDocumentEntry resetEntry(int lastRevision) {
        LegalDocumentEntry entry = new LegalDocumentEntry();
        entry.setLastRevision(lastRevision);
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
