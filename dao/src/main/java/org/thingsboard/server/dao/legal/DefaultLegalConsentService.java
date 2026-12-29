// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import com.fasterxml.jackson.core.type.TypeReference;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalConsentEntry;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;
import org.thingsboard.server.common.data.settings.UserSettings;
import org.thingsboard.server.common.data.settings.UserSettingsType;
import org.thingsboard.server.dao.user.UserSettingsService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DefaultLegalConsentService implements LegalConsentService {

    private final LegalDocumentsService legalDocumentsService;
    private final UserSettingsService userSettingsService;

    @Override
    public Map<String, LegalConsentEntry> findConsent(TenantId tenantId, UserId userId) {
        UserSettings settings = userSettingsService.findUserSettings(tenantId, userId, UserSettingsType.LEGAL_CONSENT);
        Map<String, LegalConsentEntry> consent = settings != null && settings.getSettings() != null
                ? JacksonUtil.convertValue(settings.getSettings(), new TypeReference<LinkedHashMap<String, LegalConsentEntry>>() {}) : null;
        return consent != null ? consent : new LinkedHashMap<>();
    }

    @Override
    public List<ResolvedLegalDocument> findPendingDocuments(User user) {
        List<ResolvedLegalDocument> required = legalDocumentsService.resolveForUser(user).getRequiredDocuments();
        if (required.isEmpty()) {
            return List.of();
        }
        return LegalConsents.pending(findConsent(user.getTenantId(), user.getId()), required);
    }

    @Override
    public void recordAcceptance(User user, List<ResolvedLegalDocument> accepted, LegalConsentChannel channel) {
        if (accepted.isEmpty()) {
            return;
        }
        ResolvedLegalDocuments resolved = legalDocumentsService.resolveForUser(user);
        Set<String> activeKeys = resolved.getDocuments().stream().map(ResolvedLegalDocument::getKey).collect(Collectors.toSet());
        LegalDocumentsService.ProviderLevel provider = legalDocumentsService.findProviderLevel(user);
        String appTitle = provider != null ? legalDocumentsService.getAppTitle(provider) : null;

        Map<String, LegalConsentEntry> consent = findConsent(user.getTenantId(), user.getId());
        LegalConsents.record(consent, accepted, activeKeys, appTitle, channel, System.currentTimeMillis());

        UserSettings settings = new UserSettings();
        settings.setUserId(user.getId());
        settings.setType(UserSettingsType.LEGAL_CONSENT);
        settings.setSettings(JacksonUtil.valueToTree(consent));
        userSettingsService.saveUserSettings(user.getTenantId(), settings);
    }

}
