// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import lombok.extern.slf4j.Slf4j;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentScope;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

@Slf4j
public final class LegalDocumentsResolver {

    public static final int MAX_ADDITIONAL_DOCUMENTS = 20;
    public static final String SYSTEM_SOURCE = "SYSTEM";

    private LegalDocumentsResolver() {
    }

    /**
     * @param chain the provider levels of the users being resolved, top-down: system first, the users' direct owner last.
     *              A level whose documents do not count (no white labeling) is present with null settings.
     */
    public static ResolvedLegalDocuments resolve(List<Level> chain) {
        boolean enabled = false;
        Map<String, DocumentState> main = new LinkedHashMap<>();
        Map<String, DocumentState> additional = new LinkedHashMap<>();
        for (int i = 0; i < chain.size(); i++) {
            Level level = chain.get(i);
            if (i > 0) {
                additional.values().removeIf(doc -> doc.scope == LegalDocumentScope.DIRECT || !doc.enabled);
            }
            LegalDocumentsSettings settings = level.settings();
            if (settings == null) {
                continue;
            }
            enabled |= Boolean.TRUE.equals(settings.getEnabled());
            Map<String, LegalDocumentEntry> entries = settings.getDocuments() != null ? settings.getDocuments() : Map.of();
            for (String key : List.of(TERMS_OF_USE, PRIVACY_POLICY)) {
                LegalDocumentEntry entry = entries.get(key);
                if (entry != null && entry.getContent() != null) {
                    main.put(key, new DocumentState(key, level.source(), null, true, entry.getContent()));
                }
            }
            List<Map.Entry<String, LegalDocumentEntry>> additionalEntries = entries.entrySet().stream()
                    .filter(e -> LegalDocumentsSettings.isAdditionalDocument(e.getKey()) && e.getValue() != null)
                    .sorted(Comparator.comparing((Map.Entry<String, LegalDocumentEntry> e) -> orderOf(e.getValue())).thenComparing(Map.Entry::getKey))
                    .toList();
            for (Map.Entry<String, LegalDocumentEntry> e : additionalEntries) {
                LegalDocumentEntry entry = e.getValue();
                DocumentState inherited = additional.get(e.getKey());
                if (inherited != null) {
                    if (Boolean.FALSE.equals(entry.getEnabled())) {
                        inherited.enabled = false;
                    }
                    if (entry.getContent() != null) {
                        inherited.content = entry.getContent();
                        inherited.contentSource = level.source();
                    }
                } else if (entry.getContent() != null) {
                    LegalDocumentScope scope = entry.getScope() != null ? entry.getScope() : LegalDocumentScope.ALL_BELOW;
                    additional.put(e.getKey(), new DocumentState(e.getKey(), level.source(), scope, Boolean.TRUE.equals(entry.getEnabled()), entry.getContent()));
                }
            }
        }

        List<ResolvedLegalDocument> result = new ArrayList<>();
        for (String key : List.of(TERMS_OF_USE, PRIVACY_POLICY)) {
            DocumentState doc = main.get(key);
            if (doc != null) {
                result.add(doc.toResolved(enabled));
            } else if (enabled) {
                log.warn("Legal documents are enabled but {} has no text, it is not required", key);
            }
        }
        List<DocumentState> additionalDocs = new ArrayList<>(additional.values());
        if (additionalDocs.size() > MAX_ADDITIONAL_DOCUMENTS) {
            log.warn("{} additional legal documents resolved, only the first {} are used", additionalDocs.size(), MAX_ADDITIONAL_DOCUMENTS);
            additionalDocs = additionalDocs.subList(0, MAX_ADDITIONAL_DOCUMENTS);
        }
        for (DocumentState doc : additionalDocs) {
            result.add(doc.toResolved(enabled && doc.enabled));
        }
        return new ResolvedLegalDocuments(enabled, result);
    }

    public static String sourceOf(TenantId tenantId, CustomerId customerId) {
        if (tenantId == null || tenantId.isSysTenantId()) {
            return SYSTEM_SOURCE;
        }
        if (customerId != null && !customerId.isNullUid()) {
            return "CUSTOMER_" + customerId.getId();
        }
        return "TENANT_" + tenantId.getId();
    }

    private static int orderOf(LegalDocumentEntry entry) {
        return entry.getOrder() != null ? entry.getOrder() : Integer.MAX_VALUE;
    }

    public record Level(TenantId tenantId, CustomerId customerId, LegalDocumentsSettings settings) {

        public String source() {
            return sourceOf(tenantId, customerId);
        }

    }

    private static class DocumentState {

        private final String key;
        private final String definedBy;
        private final LegalDocumentScope scope;
        private boolean enabled;
        private LegalDocumentContentInfo content;
        private String contentSource;

        private DocumentState(String key, String definedBy, LegalDocumentScope scope, boolean enabled, LegalDocumentContentInfo content) {
            this.key = key;
            this.definedBy = definedBy;
            this.scope = scope;
            this.enabled = enabled;
            this.content = content;
            this.contentSource = definedBy;
        }

        private ResolvedLegalDocument toResolved(boolean required) {
            return ResolvedLegalDocument.builder()
                    .key(key)
                    .title(content.getTitle())
                    .source(contentSource)
                    .revision(content.getRevision())
                    .hash(content.getHash())
                    .required(required)
                    .scope(scope)
                    .definedBy(definedBy)
                    .build();
        }

    }

}
