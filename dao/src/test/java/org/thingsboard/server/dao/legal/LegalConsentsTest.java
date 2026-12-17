// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.legal.LegalAcceptance;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalConsentEntry;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

class LegalConsentsTest {

    private final Map<String, LegalConsentEntry> consent = new LinkedHashMap<>();

    @Test
    void everyRequiredDocumentIsPendingUntilAccepted() {
        List<ResolvedLegalDocument> required = List.of(doc(TERMS_OF_USE, "SYSTEM", 1), doc(PRIVACY_POLICY, "SYSTEM", 1));

        assertThat(LegalConsents.pending(consent, required)).hasSize(2);

        record(1000, doc(TERMS_OF_USE, "SYSTEM", 1));

        assertThat(LegalConsents.pending(consent, required)).extracting(ResolvedLegalDocument::getKey).containsExactly(PRIVACY_POLICY);
    }

    @Test
    void newRevisionOrSourceIsPendingButAcceptedHistoryIsNot() {
        record(1000, doc(TERMS_OF_USE, "SYSTEM", 1));

        assertThat(LegalConsents.isAccepted(consent, doc(TERMS_OF_USE, "SYSTEM", 2))).isFalse();
        assertThat(LegalConsents.isAccepted(consent, doc(TERMS_OF_USE, "TENANT_x", 1))).isFalse();
        assertThat(LegalConsents.isAccepted(consent, doc(TERMS_OF_USE, "SYSTEM", 1).toBuilder().hash("sha256:edited").build())).isTrue();

        record(2000, doc(TERMS_OF_USE, "TENANT_x", 1));

        assertThat(LegalConsents.isAccepted(consent, doc(TERMS_OF_USE, "SYSTEM", 1))).isTrue();
        assertThat(LegalConsents.isAccepted(consent, doc(TERMS_OF_USE, "TENANT_x", 1))).isTrue();
    }

    @Test
    void historyKeepsThreeDistinctPreviousAcceptances() {
        for (int revision = 1; revision <= 5; revision++) {
            record(revision * 1000L, doc(TERMS_OF_USE, "SYSTEM", revision));
        }
        record(6000, doc(TERMS_OF_USE, "SYSTEM", 3));

        LegalConsentEntry entry = consent.get(TERMS_OF_USE);
        assertThat(entry.getCurrent().getRevision()).isEqualTo(3);
        assertThat(entry.getHistory()).extracting(LegalAcceptance::getRevision).containsExactly(5, 4, 2);
    }

    @Test
    void snapshotsAreShortPlainText() {
        ResolvedLegalDocument doc = doc("d_aaaaaaaaaaaaaaaa", "SYSTEM", 1).toBuilder().title("AI <b>consent</b> {{x}}").build();

        LegalConsents.record(consent, List.of(doc), Set.of(), "<img src=x onerror=alert(1)>Acme " + "a".repeat(300),
                LegalConsentChannel.SIGNUP, 1000);

        LegalAcceptance acceptance = consent.get("d_aaaaaaaaaaaaaaaa").getCurrent();
        assertThat(acceptance.getTitle()).isEqualTo("AI consent x");
        assertThat(acceptance.getAppTitle()).startsWith("Acme a").hasSize(LegalConsents.MAX_SNAPSHOT_LENGTH);
        assertThat(acceptance.getChannel()).isEqualTo(LegalConsentChannel.SIGNUP);
        assertThat(acceptance.getAcceptedTs()).isEqualTo(1000);
    }

    @Test
    void oldestInactiveKeysArePrunedAboveTheCap() {
        for (int i = 0; i < LegalConsents.MAX_KEYS + 2; i++) {
            record(i, doc(key(i), "SYSTEM", 1));
        }
        record(100, doc(TERMS_OF_USE, "SYSTEM", 1));

        assertThat(consent).hasSize(LegalConsents.MAX_KEYS);
        assertThat(consent).containsKey(TERMS_OF_USE).containsKey(key(0)).doesNotContainKeys(key(1), key(2), key(3));
    }

    private void record(long ts, ResolvedLegalDocument document) {
        LegalConsents.record(consent, List.of(document), Set.of(TERMS_OF_USE, key(0)), "ThingsBoard", LegalConsentChannel.WEB, ts);
    }

    private static String key(int i) {
        return String.format("d_%016d", i);
    }

    private static ResolvedLegalDocument doc(String key, String source, int revision) {
        return ResolvedLegalDocument.builder().key(key).source(source).revision(revision).hash("sha256:" + revision).required(true).build();
    }

}
