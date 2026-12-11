// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.auth.legal;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.AcceptedLegalDocument;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalConsentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentsInfo;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.dao.audit.AuditLogService;
import org.thingsboard.server.dao.legal.LegalConsentService;
import org.thingsboard.server.dao.legal.LegalConsents;
import org.thingsboard.server.dao.legal.LegalDocumentsService;
import org.thingsboard.server.dao.legal.LegalDocumentsService.ProviderLevel;

import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class LegalAcceptanceService {

    static final String DOCUMENTS_CHANGED_MESSAGE = "Legal documents have changed. Review them and accept again";
    static final String SIGN_UP_ACCEPTANCE_REQUIRED_MESSAGE = "Accept the Terms of Use, Privacy Policy and other required legal documents to sign up";

    private final LegalDocumentsService legalDocumentsService;
    private final LegalConsentService legalConsentService;
    private final LegalAcceptanceGate legalAcceptanceGate;
    private final AuditLogService auditLogService;

    public LegalDocumentsInfo getPendingDocuments(User user) {
        List<ResolvedLegalDocument> pending = legalConsentService.findPendingDocuments(user);
        return new LegalDocumentsInfo(!pending.isEmpty(), getAppTitle(user), pending.stream().map(LegalDocumentInfo::of).toList());
    }

    public LegalDocumentsInfo getUserDocuments(User user) {
        List<ResolvedLegalDocument> required = legalDocumentsService.resolveForUser(user).getRequiredDocuments();
        if (required.isEmpty()) {
            return LegalDocumentsInfo.inactive();
        }
        Map<String, LegalConsentEntry> consent = legalConsentService.findConsent(user.getTenantId(), user.getId());
        List<LegalDocumentInfo> documents = required.stream().map(document -> {
            LegalDocumentInfo info = LegalDocumentInfo.of(document);
            info.setAcceptance(LegalConsents.findAcceptance(consent, document));
            return info;
        }).toList();
        return new LegalDocumentsInfo(true, getAppTitle(user), documents);
    }

    public LegalDocumentInfo getUserDocumentText(User user, String key) {
        return legalDocumentsService.resolveForUser(user).getRequiredDocuments().stream()
                .filter(document -> document.getKey().equals(key))
                .findFirst()
                .map(document -> withText(LegalDocumentInfo.of(document), legalDocumentsService.findRenderedText(user.getTenantId(), document, getAppTitle(user))))
                .orElse(null);
    }

    public void accept(User user, List<AcceptedLegalDocument> accepted) throws ThingsboardException {
        List<ResolvedLegalDocument> pending = legalConsentService.findPendingDocuments(user);
        if (pending.isEmpty()) {
            return;
        }
        checkAccepted(pending, accepted, true);
        record(user, pending, LegalConsentChannel.WEB);
    }

    public void decline(User user) {
        List<ResolvedLegalDocument> pending = legalConsentService.findPendingDocuments(user);
        auditLogService.logEntityAction(user.getTenantId(), user.getCustomerId(), user.getId(), user.getName(), user.getId(), user,
                ActionType.LEGAL_DOCUMENTS_DECLINED, null, pending);
    }

    public LegalDocumentsInfo getSignUpDocuments(TenantId tenantId, boolean mobile) {
        List<ResolvedLegalDocument> required = findSignUpDocuments(tenantId, mobile);
        if (required.isEmpty()) {
            return LegalDocumentsInfo.inactive();
        }
        List<LegalDocumentInfo> documents = required.stream().map(document -> {
            LegalDocumentInfo info = LegalDocumentInfo.of(document);
            info.setSource(null);
            return info;
        }).toList();
        return new LegalDocumentsInfo(true, getSignUpAppTitle(tenantId), documents);
    }

    public LegalDocumentInfo getSignUpDocumentText(TenantId tenantId, String key, boolean mobile) {
        return findSignUpDocuments(tenantId, mobile).stream()
                .filter(document -> document.getKey().equals(key))
                .findFirst()
                .map(document -> {
                    LegalDocumentInfo info = LegalDocumentInfo.of(document);
                    info.setSource(null);
                    return withText(info, legalDocumentsService.findRenderedText(tenantId, document, getSignUpAppTitle(tenantId)));
                })
                .orElse(null);
    }

    public List<ResolvedLegalDocument> validateSignUp(TenantId tenantId, List<AcceptedLegalDocument> accepted, boolean mobile) throws ThingsboardException {
        List<ResolvedLegalDocument> required = findSignUpDocuments(tenantId, mobile);
        if (required.isEmpty()) {
            return List.of();
        }
        if (accepted == null) {
            // older mobile apps can't show the documents: they are asked to accept them on activation
            if (mobile) {
                return List.of();
            }
            throw new ThingsboardException(SIGN_UP_ACCEPTANCE_REQUIRED_MESSAGE, ThingsboardErrorCode.BAD_REQUEST_PARAMS);
        }
        checkAccepted(required, accepted, false);
        return required;
    }

    public void recordSignUp(User user, List<ResolvedLegalDocument> accepted) {
        if (accepted.isEmpty()) {
            return;
        }
        try {
            record(user, accepted, LegalConsentChannel.SIGNUP);
        } catch (Exception e) {
            log.error("[{}][{}] Failed to record legal documents accepted on sign-up", user.getTenantId(), user.getId(), e);
        }
    }

    private void record(User user, List<ResolvedLegalDocument> accepted, LegalConsentChannel channel) {
        legalConsentService.recordAcceptance(user, accepted, channel);
        auditLogService.logEntityAction(user.getTenantId(), user.getCustomerId(), user.getId(), user.getName(), user.getId(), user,
                ActionType.LEGAL_DOCUMENTS_ACCEPTED, null, accepted, channel);
    }

    public boolean isSignUpActive(TenantId tenantId) {
        return !findSignUpDocuments(tenantId, false).isEmpty();
    }

    // mobile sign-ups create customers without the sign-up mark, so they get the tenant's Legal documents
    private List<ResolvedLegalDocument> findSignUpDocuments(TenantId tenantId, boolean mobile) {
        if (!legalAcceptanceGate.isEnforcementEnabled()) {
            return List.of();
        }
        try {
            return (mobile ? legalDocumentsService.resolveForClientsOf(tenantId, null) : legalDocumentsService.resolveForSignUp(tenantId)).getRequiredDocuments();
        } catch (Exception e) {
            log.error("[{}] Failed to resolve legal documents for sign-up", tenantId, e);
            return List.of();
        }
    }

    private String getAppTitle(User user) {
        ProviderLevel providerLevel = legalDocumentsService.findProviderLevel(user);
        return providerLevel != null ? legalDocumentsService.getAppTitle(providerLevel) : null;
    }

    private String getSignUpAppTitle(TenantId tenantId) {
        return legalDocumentsService.getAppTitle(new ProviderLevel(tenantId, null));
    }

    static void checkAccepted(List<ResolvedLegalDocument> required, List<AcceptedLegalDocument> accepted, boolean checkSource) throws ThingsboardException {
        for (ResolvedLegalDocument document : required) {
            boolean found = accepted.stream().anyMatch(acceptedDocument -> acceptedDocument != null
                    && document.getKey().equals(acceptedDocument.getKey())
                    && document.getRevision() == acceptedDocument.getRevision()
                    && Objects.equals(document.getHash(), acceptedDocument.getHash())
                    && (!checkSource || Objects.equals(document.getSource(), acceptedDocument.getSource())));
            if (!found) {
                throw new ThingsboardException(DOCUMENTS_CHANGED_MESSAGE, ThingsboardErrorCode.VERSION_CONFLICT);
            }
        }
    }

    private static LegalDocumentInfo withText(LegalDocumentInfo info, String text) {
        info.setText(text);
        return info;
    }

}
