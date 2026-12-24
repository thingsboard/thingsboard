// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.service;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.LegalAcceptance;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalConsentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.settings.UserSettings;
import org.thingsboard.server.common.data.settings.UserSettingsType;
import org.thingsboard.server.dao.legal.LegalConsentService;
import org.thingsboard.server.dao.legal.LegalConsents;
import org.thingsboard.server.dao.legal.LegalDocumentsService;
import org.thingsboard.server.dao.user.UserService;
import org.thingsboard.server.dao.user.UserSettingsService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

@DaoSqlTest
public class LegalConsentServiceTest extends AbstractServiceTest {

    @Autowired
    LegalConsentService legalConsentService;
    @Autowired
    LegalDocumentsService legalDocumentsService;
    @Autowired
    UserService userService;
    @Autowired
    UserSettingsService userSettingsService;

    private User tenantAdmin;

    @Before
    public void before() {
        User user = new User();
        user.setAuthority(Authority.TENANT_ADMIN);
        user.setTenantId(tenantId);
        user.setEmail("legal-tenant@thingsboard.org");
        tenantAdmin = userService.saveUser(TenantId.SYS_TENANT_ID, user);
    }

    @After
    public void after() {
        legalDocumentsService.deleteSettings(TenantId.SYS_TENANT_ID, null);
    }

    @Test
    public void testNothingIsPendingWhileDisabled() {
        saveSystem(false, "<p>tou</p>", false);

        assertThat(legalConsentService.findPendingDocuments(tenantAdmin)).isEmpty();
    }

    @Test
    public void testAcceptanceClearsPendingUntilRequiredAgain() {
        saveSystem(true, "<p>tou</p>", false);
        List<ResolvedLegalDocument> pending = legalConsentService.findPendingDocuments(tenantAdmin);
        assertThat(pending).extracting(ResolvedLegalDocument::getKey).containsExactly(TERMS_OF_USE, PRIVACY_POLICY);

        legalConsentService.recordAcceptance(tenantAdmin, pending, LegalConsentChannel.WEB);

        assertThat(legalConsentService.findPendingDocuments(tenantAdmin)).isEmpty();
        LegalAcceptance acceptance = legalConsentService.findConsent(tenantId, tenantAdmin.getId()).get(TERMS_OF_USE).getCurrent();
        assertThat(acceptance.getSource()).isEqualTo("SYSTEM");
        assertThat(acceptance.getRevision()).isEqualTo(1);
        assertThat(acceptance.getHash()).isEqualTo(pending.get(0).getHash());
        assertThat(acceptance.getAppTitle()).isNotBlank();
        assertThat(acceptance.getChannel()).isEqualTo(LegalConsentChannel.WEB);

        saveSystem(true, "<p>tou, typo fixed</p>", false);
        assertThat(legalConsentService.findPendingDocuments(tenantAdmin)).isEmpty();

        saveSystem(true, "<p>tou, typo fixed</p>", true);
        assertThat(legalConsentService.findPendingDocuments(tenantAdmin))
                .extracting(ResolvedLegalDocument::getKey, ResolvedLegalDocument::getRevision)
                .containsExactly(tuple(TERMS_OF_USE, 2));
    }

    @Test
    public void testWorstCaseRecordFitsUserSettings() {
        String hostile = "<script>alert(1)</script>{{constructor}}\"\\\u0001&'" + "\"".repeat(300);
        Map<String, LegalConsentEntry> consent = new LinkedHashMap<>();
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            keys.add(String.format("d_%016d", i));
        }
        for (int i = 0; i < 4; i++) {
            List<ResolvedLegalDocument> docs = new ArrayList<>();
            for (String key : keys) {
                docs.add(ResolvedLegalDocument.builder().key(key).title(hostile).revision(Integer.MAX_VALUE - i)
                        .source("CUSTOMER_" + UUID.randomUUID()).hash("sha256:" + "f".repeat(64)).build());
            }
            LegalConsents.record(consent, docs, Set.copyOf(keys), hostile, LegalConsentChannel.SIGNUP, Long.MAX_VALUE);
        }
        assertThat(consent.get(keys.get(0)).getHistory()).hasSize(3);

        UserSettings settings = new UserSettings();
        settings.setUserId(tenantAdmin.getId());
        settings.setType(UserSettingsType.LEGAL_CONSENT);
        settings.setSettings(JacksonUtil.valueToTree(consent));
        assertThat(settings.getSettings().toString().length()).isLessThan(100_000);
        userSettingsService.saveUserSettings(tenantId, settings);

        assertThat(legalConsentService.findConsent(tenantId, tenantAdmin.getId())).hasSize(30);
    }

    private void saveSystem(boolean enabled, String touText, boolean requireAgain) {
        LegalDocumentUpdate tou = new LegalDocumentUpdate();
        tou.setKey(TERMS_OF_USE);
        tou.setText(touText);
        tou.setRequireAgain(requireAgain);
        tou.setEnabled(enabled);
        LegalDocumentUpdate pp = new LegalDocumentUpdate();
        pp.setKey(PRIVACY_POLICY);
        pp.setText("<p>pp</p>");
        pp.setEnabled(enabled);
        LegalDocumentsUpdateRequest request = new LegalDocumentsUpdateRequest();
        request.setDocuments(List.of(tou, pp));
        legalDocumentsService.saveSettings(TenantId.SYS_TENANT_ID, null, request, null);
    }

}
