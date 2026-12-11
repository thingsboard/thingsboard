// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.auth.legal;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.dao.legal.LegalConsentService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;

@Slf4j
@Component
@RequiredArgsConstructor
public class LegalAcceptanceGate {

    private final LegalConsentService legalConsentService;

    @Getter
    @Value("${security.legal_documents.enforcement_enabled:true}")
    private boolean enforcementEnabled;

    public boolean isAcceptanceRequired(SecurityUser user) {
        if (!enforcementEnabled || !isGated(user)) {
            return false;
        }
        try {
            return !legalConsentService.findPendingDocuments(user).isEmpty();
        } catch (Exception e) {
            log.error("[{}][{}] Failed to check legal documents acceptance, issuing a full token", user.getTenantId(), user.getId(), e);
            return false;
        }
    }

    static boolean isGated(SecurityUser user) {
        Authority authority = user.getAuthority();
        UserPrincipal principal = user.getUserPrincipal();
        return (authority == Authority.TENANT_ADMIN || authority == Authority.CUSTOMER_USER)
                && principal != null && principal.getType() == UserPrincipal.Type.USER_NAME
                && user.getImpersonatedBy() == null;
    }

}
