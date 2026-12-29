// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.auth.legal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.legal.LegalConsentService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class LegalAcceptanceGateTest {

    private final LegalConsentService legalConsentService = mock(LegalConsentService.class);
    private final LegalAcceptanceGate gate = new LegalAcceptanceGate(legalConsentService);

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(gate, "enforcementEnabled", true);
        when(legalConsentService.findPendingDocuments(any())).thenReturn(List.of(ResolvedLegalDocument.builder().key("termsOfUse").build()));
    }

    @Test
    void tenantAdminsAndCustomerUsersWithPendingDocumentsAreGated() {
        assertThat(gate.isAcceptanceRequired(user(Authority.TENANT_ADMIN, UserPrincipal.Type.USER_NAME))).isTrue();
        assertThat(gate.isAcceptanceRequired(user(Authority.CUSTOMER_USER, UserPrincipal.Type.USER_NAME))).isTrue();

        when(legalConsentService.findPendingDocuments(any())).thenReturn(List.of());
        assertThat(gate.isAcceptanceRequired(user(Authority.TENANT_ADMIN, UserPrincipal.Type.USER_NAME))).isFalse();
    }

    @Test
    void sysadminPublicAndImpersonatedSessionsAreExempt() {
        SecurityUser impersonated = user(Authority.CUSTOMER_USER, UserPrincipal.Type.USER_NAME);
        impersonated.setImpersonatedBy(new UserId(UUID.randomUUID()));

        assertThat(gate.isAcceptanceRequired(user(Authority.SYS_ADMIN, UserPrincipal.Type.USER_NAME))).isFalse();
        assertThat(gate.isAcceptanceRequired(user(Authority.CUSTOMER_USER, UserPrincipal.Type.PUBLIC_ID))).isFalse();
        assertThat(gate.isAcceptanceRequired(impersonated)).isFalse();
        verifyNoInteractions(legalConsentService);
    }

    @Test
    void killSwitchDisablesTheGate() {
        ReflectionTestUtils.setField(gate, "enforcementEnabled", false);

        assertThat(gate.isAcceptanceRequired(user(Authority.TENANT_ADMIN, UserPrincipal.Type.USER_NAME))).isFalse();
        verifyNoInteractions(legalConsentService);
    }

    @Test
    void failuresIssueAFullToken() {
        when(legalConsentService.findPendingDocuments(any())).thenThrow(new RuntimeException("db is down"));

        assertThat(gate.isAcceptanceRequired(user(Authority.TENANT_ADMIN, UserPrincipal.Type.USER_NAME))).isFalse();
    }

    private static SecurityUser user(Authority authority, UserPrincipal.Type principalType) {
        SecurityUser user = new SecurityUser(new UserId(UUID.randomUUID()));
        user.setAuthority(authority);
        user.setTenantId(authority == Authority.SYS_ADMIN ? TenantId.SYS_TENANT_ID : TenantId.fromUUID(UUID.randomUUID()));
        if (authority == Authority.CUSTOMER_USER) {
            user.setCustomerId(new CustomerId(UUID.randomUUID()));
        }
        user.setEmail("user@thingsboard.org");
        user.setUserPrincipal(new UserPrincipal(principalType, user.getEmail()));
        return user;
    }

}
