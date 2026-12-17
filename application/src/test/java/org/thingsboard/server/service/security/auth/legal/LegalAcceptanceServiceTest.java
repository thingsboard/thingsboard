// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.auth.legal;

import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.legal.AcceptedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LegalAcceptanceServiceTest {

    private static final List<ResolvedLegalDocument> REQUIRED = List.of(
            ResolvedLegalDocument.builder().key("TERMS_OF_USE").source("SYSTEM").revision(2).hash("sha256:a").required(true).build(),
            ResolvedLegalDocument.builder().key("PRIVACY_POLICY").source("SYSTEM").revision(1).hash("sha256:b").required(true).build());

    @Test
    void acceptsDocumentsAsTheyWereShown() {
        List<AcceptedLegalDocument> accepted = List.of(
                new AcceptedLegalDocument("PRIVACY_POLICY", "SYSTEM", 1, "sha256:b"),
                new AcceptedLegalDocument("TERMS_OF_USE", "SYSTEM", 2, "sha256:a"),
                new AcceptedLegalDocument("d_0123456789abcdef", "SYSTEM", 1, "sha256:c"));

        assertThatCode(() -> LegalAcceptanceService.checkAccepted(REQUIRED, accepted, true)).doesNotThrowAnyException();
    }

    @Test
    void rejectsChangedOrMissingDocuments() {
        assertConflict(List.of(new AcceptedLegalDocument("TERMS_OF_USE", "SYSTEM", 2, "sha256:a")), true);
        assertConflict(List.of(new AcceptedLegalDocument("TERMS_OF_USE", "SYSTEM", 1, "sha256:a"),
                new AcceptedLegalDocument("PRIVACY_POLICY", "SYSTEM", 1, "sha256:b")), true);
        assertConflict(List.of(new AcceptedLegalDocument("TERMS_OF_USE", "SYSTEM", 2, "sha256:edited"),
                new AcceptedLegalDocument("PRIVACY_POLICY", "SYSTEM", 1, "sha256:b")), true);
        assertConflict(List.of(new AcceptedLegalDocument("TERMS_OF_USE", "TENANT_x", 2, "sha256:a"),
                new AcceptedLegalDocument("PRIVACY_POLICY", "SYSTEM", 1, "sha256:b")), true);
    }

    @Test
    void signUpIgnoresSource() {
        List<AcceptedLegalDocument> accepted = List.of(
                new AcceptedLegalDocument("TERMS_OF_USE", null, 2, "sha256:a"),
                new AcceptedLegalDocument("PRIVACY_POLICY", null, 1, "sha256:b"));

        assertThatCode(() -> LegalAcceptanceService.checkAccepted(REQUIRED, accepted, false)).doesNotThrowAnyException();
    }

    private static void assertConflict(List<AcceptedLegalDocument> accepted, boolean checkSource) {
        assertThatThrownBy(() -> LegalAcceptanceService.checkAccepted(REQUIRED, accepted, checkSource))
                .isInstanceOf(ThingsboardException.class)
                .extracting(e -> ((ThingsboardException) e).getErrorCode())
                .isEqualTo(ThingsboardErrorCode.VERSION_CONFLICT);
    }

}
