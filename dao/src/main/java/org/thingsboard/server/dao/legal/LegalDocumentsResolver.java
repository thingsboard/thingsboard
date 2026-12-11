// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;

public final class LegalDocumentsResolver {

    public static final String SYSTEM_SOURCE = "SYSTEM";
    public static final String SIGN_UP_SOURCE_PREFIX = "SIGN_UP_";

    private LegalDocumentsResolver() {
    }

    /**
     * The lowest level that uses its own documents (the system level at least) defines the documents and which of them are required;
     * the levels above and below it add nothing. The tenant's sign-up versions replace the text of its Terms of Use and Privacy Policy
     * unless a customer uses its own documents.
     *
     * @param chain the provider levels of the users being resolved, top-down: system first, the users' direct owner last.
     *              A level whose documents do not count (no white labeling) is present with null settings.
     *              The tenant level of customers created by the web sign-up carries the sign-up versions of the main documents.
     */
    public static ResolvedLegalDocuments resolve(List<Level> chain) {
        int owner = 0;
        for (int i = 1; i < chain.size(); i++) {
            if (chain.get(i).settings() != null && chain.get(i).settings().usesOwnDocuments()) {
                owner = i;
            }
        }
        Level ownerLevel = chain.get(owner);
        Map<String, LegalDocumentEntry> entries = ownerLevel.settings() != null && ownerLevel.settings().getDocuments() != null
                ? ownerLevel.settings().getDocuments() : Map.of();
        Level signUpLevel = owner <= 1 ? chain.stream().limit(2).filter(level -> level.signUpDocuments() != null).findFirst().orElse(null) : null;

        List<ResolvedLegalDocument> result = new ArrayList<>();
        for (String key : List.of(TERMS_OF_USE, PRIVACY_POLICY)) {
            LegalDocumentEntry entry = entries.get(key);
            if (entry == null || entry.getContent() == null) {
                continue;
            }
            boolean required = Boolean.TRUE.equals(entry.getEnabled());
            LegalDocumentEntry signUpEntry = signUpLevel != null ? signUpLevel.signUpDocuments().get(key) : null;
            if (signUpEntry != null && signUpEntry.getContent() != null) {
                LegalDocumentContentInfo signUp = signUpEntry.getContent();
                String title = signUp.getTitle() != null ? signUp.getTitle() : entry.getContent().getTitle();
                result.add(toResolved(key, signUpSourceOf(signUpLevel.tenantId()), required, signUp, title));
            } else {
                result.add(toResolved(key, ownerLevel.source(), required, entry.getContent(), entry.getContent().getTitle()));
            }
        }
        entries.entrySet().stream()
                .filter(e -> LegalDocumentsSettings.isAdditionalDocument(e.getKey()) && e.getValue() != null && e.getValue().getContent() != null)
                .sorted(Comparator.comparing((Map.Entry<String, LegalDocumentEntry> e) -> orderOf(e.getValue())).thenComparing(Map.Entry::getKey))
                .forEach(e -> result.add(toResolved(e.getKey(), ownerLevel.source(), Boolean.TRUE.equals(e.getValue().getEnabled()),
                        e.getValue().getContent(), e.getValue().getContent().getTitle())));
        return new ResolvedLegalDocuments(result.stream().anyMatch(ResolvedLegalDocument::isRequired), result);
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

    public static String signUpSourceOf(TenantId tenantId) {
        return SIGN_UP_SOURCE_PREFIX + tenantId.getId();
    }

    private static int orderOf(LegalDocumentEntry entry) {
        return entry.getOrder() != null ? entry.getOrder() : Integer.MAX_VALUE;
    }

    private static ResolvedLegalDocument toResolved(String key, String source, boolean required, LegalDocumentContentInfo content, String title) {
        return ResolvedLegalDocument.builder()
                .key(key)
                .title(title)
                .source(source)
                .revision(content.getRevision())
                .hash(content.getHash())
                .required(required)
                .definedBy(source)
                .build();
    }

    public record Level(TenantId tenantId, CustomerId customerId, LegalDocumentsSettings settings, Map<String, LegalDocumentEntry> signUpDocuments) {

        public Level(TenantId tenantId, CustomerId customerId, LegalDocumentsSettings settings) {
            this(tenantId, customerId, settings, null);
        }

        public String source() {
            return sourceOf(tenantId, customerId);
        }

    }

}
