// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.LegalSignUpSettings;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;
import org.thingsboard.server.common.data.legal.SignUpLegalDocumentUpdate;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.wl.WhiteLabeling;
import org.thingsboard.server.common.data.wl.WhiteLabelingParams;
import org.thingsboard.server.common.data.wl.WhiteLabelingType;
import org.thingsboard.server.dao.customer.CustomerService;
import org.thingsboard.server.dao.legal.LegalDocumentsResolver.Level;
import org.thingsboard.server.dao.subscription.SubscriptionService;
import org.thingsboard.server.dao.user.UserDao;
import org.thingsboard.server.dao.wl.WhiteLabelingService;
import org.thingsboard.server.exception.DataValidationException;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.isAdditionalDocument;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.isMainDocument;

@Service
@Slf4j
@RequiredArgsConstructor
public class DefaultLegalDocumentsService implements LegalDocumentsService {

    public static final int MAX_OWN_ADDITIONAL_DOCUMENTS = 10;
    public static final int MAX_TEXT_LENGTH = 200_000;
    public static final int MAX_TOTAL_TEXT_LENGTH = 2_000_000;
    static final String DEFAULT_APP_TITLE = "ThingsBoard";
    private static final int MAX_CUSTOMER_DEPTH = 100;
    private static final String KEY_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WhiteLabelingService whiteLabelingService;
    private final CustomerService customerService;
    private final SubscriptionService subscriptionService;
    private final UserDao userDao;

    @Override
    public LegalDocumentsSettings findSettings(TenantId tenantId, CustomerId customerId) {
        JsonNode settings = findRow(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS);
        LegalDocumentsSettings result = settings != null ? JacksonUtil.treeToValue(settings, LegalDocumentsSettings.class) : null;
        return result != null ? result : new LegalDocumentsSettings();
    }

    @Override
    public Map<String, String> findTexts(TenantId tenantId, CustomerId customerId) {
        JsonNode texts = findRow(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS_TEXT);
        Map<String, String> result = texts != null ? JacksonUtil.convertValue(texts, new TypeReference<>() {}) : null;
        return result != null ? result : Collections.emptyMap();
    }

    @Override
    @Transactional
    public LegalDocumentsSettings saveSettings(TenantId tenantId, CustomerId customerId, LegalDocumentsUpdateRequest request, UserId updatedBy) {
        LegalDocumentsSettings current = findSettings(tenantId, customerId);
        List<LegalDocumentUpdate> updates = request.getDocuments() != null ? request.getDocuments() : List.of();
        boolean system = tenantId.isSysTenantId();
        if (!system && !Boolean.FALSE.equals(request.getUseInherited())) {
            if (!updates.isEmpty()) {
                throw new DataValidationException("Documents can be changed only while the level uses its own legal documents");
            }
            // the own documents stay unused, so that their revisions continue if the level uses them again
            current.setUseInherited(null);
            persist(tenantId, customerId, current, findTexts(tenantId, customerId));
            return current;
        }
        Map<String, ResolvedLegalDocument> resolvedAbove = resolveInheritedFor(tenantId, customerId).getDocuments().stream()
                .collect(Collectors.toMap(ResolvedLegalDocument::getKey, Function.identity()));
        Map<String, LegalDocumentEntry> previousEntries = current.getDocuments() != null ? current.getDocuments() : Map.of();

        LegalDocumentsSettings result = new LegalDocumentsSettings();
        result.setUseInherited(system ? null : Boolean.FALSE);
        Map<String, String> texts = new LinkedHashMap<>();
        Set<String> seenKeys = new HashSet<>();
        int ownAdditional = 0;
        long now = System.currentTimeMillis();
        for (LegalDocumentUpdate update : updates) {
            String key = StringUtils.isEmpty(update.getKey()) ? generateKey(previousEntries.keySet(), resolvedAbove.keySet(), seenKeys) : update.getKey();
            if (!seenKeys.add(key)) {
                throw new DataValidationException("Duplicate legal document: " + key);
            }
            boolean main = isMainDocument(key);
            LegalDocumentEntry previous = previousEntries.get(key);
            if (!main && (!isAdditionalDocument(key) || (previous == null && !StringUtils.isEmpty(update.getKey())))) {
                throw new DataValidationException("Unknown legal document: " + key);
            }
            if (main && update.getOrder() != null) {
                throw new DataValidationException("Order can only be set for additional agreements");
            }

            LegalDocumentEntry entry = new LegalDocumentEntry();
            entry.setLastRevision(previous != null ? previous.getLastRevision() : 0);
            if (!StringUtils.isBlank(update.getText())) {
                String text = sanitizeText(update.getText(), key);
                ResolvedLegalDocument above = main ? resolvedAbove.get(key) : null;
                String title = titleOf(update.getTitle(), above != null ? above.getTitle() : null, !main);
                entry.setContent(nextContent(entry, previous, title, LegalDocumentsSanitizer.hash(text), update.isRequireAgain(), now, updatedBy));
                texts.put(key, text);
            } else if (update.isRequireAgain()) {
                throw new DataValidationException("Add the document text before requiring users to accept it again: " + key);
            } else if (!main) {
                throw new DataValidationException("Additional agreement text is required: " + key);
            } else if (Boolean.TRUE.equals(update.getEnabled())) {
                throw new DataValidationException("Add the document text before turning it on: " + key);
            }

            entry.setEnabled(Boolean.TRUE.equals(update.getEnabled()) ? Boolean.TRUE : Boolean.FALSE);
            if (!main) {
                ownAdditional++;
                entry.setOrder(update.getOrder());
            }
            result.getDocuments().put(key, entry);
        }
        for (String key : List.of(TERMS_OF_USE, PRIVACY_POLICY)) {
            LegalDocumentEntry previous = previousEntries.get(key);
            if (!result.getDocuments().containsKey(key) && previous != null && previous.getLastRevision() > 0) {
                LegalDocumentEntry reset = new LegalDocumentEntry();
                reset.setLastRevision(previous.getLastRevision());
                result.getDocuments().put(key, reset);
            }
        }
        validateLimits(ownAdditional, texts);
        persist(tenantId, customerId, result, texts);
        return result;
    }

    @Override
    @Transactional
    public void deleteSettings(TenantId tenantId, CustomerId customerId) {
        whiteLabelingService.deleteWhiteLabeling(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS);
        whiteLabelingService.deleteWhiteLabeling(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS_TEXT);
    }

    @Override
    public ResolvedLegalDocuments resolveForUser(User user) {
        ProviderLevel provider = findProviderLevel(user);
        return provider != null ? LegalDocumentsResolver.resolve(countedChain(provider.tenantId(), provider.customerId(), provider.signUp()))
                : ResolvedLegalDocuments.none();
    }

    @Override
    public ResolvedLegalDocuments resolveForClientsOf(TenantId tenantId, CustomerId customerId) {
        return LegalDocumentsResolver.resolve(countedChain(tenantId, customerId, false));
    }

    @Override
    public ResolvedLegalDocuments resolveForSignUp(TenantId tenantId) {
        return LegalDocumentsResolver.resolve(countedChain(tenantId, null, true));
    }

    @Override
    public ResolvedLegalDocuments resolveInheritedFor(TenantId tenantId, CustomerId customerId) {
        if (tenantId.isSysTenantId()) {
            return ResolvedLegalDocuments.none();
        }
        List<Level> chain = countedChain(tenantId, customerId, false);
        Level own = chain.get(chain.size() - 1);
        chain.set(chain.size() - 1, new Level(own.tenantId(), own.customerId(), null));
        // the documents turned off above are not shown to the levels below
        List<ResolvedLegalDocument> required = LegalDocumentsResolver.resolve(chain).getRequiredDocuments();
        return new ResolvedLegalDocuments(!required.isEmpty(), required);
    }

    @Override
    public ProviderLevel findProviderLevel(User user) {
        if (user == null || user.getAuthority() == null) {
            return null;
        }
        if (user.getAuthority() == Authority.TENANT_ADMIN) {
            return ProviderLevel.SYSTEM;
        }
        if (user.getAuthority() != Authority.CUSTOMER_USER || user.getCustomerId() == null || user.getCustomerId().isNullUid()) {
            return null;
        }
        Customer customer = customerService.findCustomerById(user.getTenantId(), user.getCustomerId());
        if (customer == null) {
            return null;
        }
        if (customer.isSubCustomer()) {
            return new ProviderLevel(user.getTenantId(), customer.getParentCustomerId());
        }
        return new ProviderLevel(user.getTenantId(), null, isSignUpCustomer(user.getTenantId(), customer.getId()));
    }

    @Override
    public String getAppTitle(ProviderLevel providerLevel) {
        String appTitle = null;
        try {
            if (subscriptionService.whiteLabelingEnabled(providerLevel.tenantId())) {
                WhiteLabelingParams params;
                if (providerLevel.tenantId().isSysTenantId()) {
                    params = whiteLabelingService.getSystemWhiteLabelingParams();
                } else if (providerLevel.customerId() == null) {
                    params = whiteLabelingService.getMergedTenantWhiteLabelingParams(providerLevel.tenantId());
                } else {
                    params = whiteLabelingService.getMergedCustomerWhiteLabelingParams(providerLevel.tenantId(), providerLevel.customerId());
                }
                appTitle = params != null ? params.getAppTitle() : null;
            }
        } catch (Exception e) {
            log.warn("[{}] Failed to get app title for legal documents", providerLevel, e);
        }
        return StringUtils.isBlank(appTitle) ? DEFAULT_APP_TITLE : appTitle;
    }

    @Override
    public String findRenderedText(TenantId tenantId, ResolvedLegalDocument document, String appTitle) {
        String text = findText(tenantId, document);
        return text != null ? LegalDocumentsSanitizer.render(text, appTitle) : null;
    }

    @Override
    public String findText(TenantId tenantId, ResolvedLegalDocument document) {
        String source = document.getSource();
        Map<String, String> texts;
        if (LegalDocumentsResolver.SYSTEM_SOURCE.equals(source)) {
            texts = findTexts(TenantId.SYS_TENANT_ID, null);
        } else if (LegalDocumentsResolver.sourceOf(tenantId, null).equals(source)) {
            texts = findTexts(tenantId, null);
        } else if (!tenantId.isSysTenantId() && LegalDocumentsResolver.signUpSourceOf(tenantId).equals(source)) {
            texts = findSignUpTexts(tenantId);
        } else if (source != null && source.startsWith("CUSTOMER_")) {
            texts = findTexts(tenantId, new CustomerId(UUID.fromString(source.substring("CUSTOMER_".length()))));
        } else {
            return null;
        }
        return texts.get(document.getKey());
    }

    @Override
    public LegalSignUpSettings findSignUpSettings(TenantId tenantId) {
        JsonNode settings = findRow(tenantId, null, WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP);
        LegalSignUpSettings result = settings != null ? JacksonUtil.treeToValue(settings, LegalSignUpSettings.class) : null;
        return result != null ? result : new LegalSignUpSettings();
    }

    @Override
    public Map<String, String> findSignUpTexts(TenantId tenantId) {
        JsonNode texts = findRow(tenantId, null, WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP_TEXT);
        Map<String, String> result = texts != null ? JacksonUtil.convertValue(texts, new TypeReference<>() {}) : null;
        return result != null ? result : Collections.emptyMap();
    }

    // touches only the documents in the request; a reset keeps the last revision so that a later version is accepted again
    @Override
    @Transactional
    public LegalSignUpSettings saveSignUpDocuments(TenantId tenantId, List<SignUpLegalDocumentUpdate> updates, UserId updatedBy) {
        if (tenantId.isSysTenantId()) {
            throw new DataValidationException("Sign-up versions of legal documents are configured by tenants");
        }
        LegalSignUpSettings settings = findSignUpSettings(tenantId);
        Map<String, String> texts = new LinkedHashMap<>(findSignUpTexts(tenantId));
        Map<String, ResolvedLegalDocument> base = resolveForClientsOf(tenantId, null).getDocuments().stream()
                .collect(Collectors.toMap(ResolvedLegalDocument::getKey, Function.identity()));
        Set<String> seenKeys = new HashSet<>();
        long now = System.currentTimeMillis();
        for (SignUpLegalDocumentUpdate update : updates != null ? updates : List.<SignUpLegalDocumentUpdate>of()) {
            String key = update.getKey();
            if (!isMainDocument(key)) {
                throw new DataValidationException("Only the Terms of Use and Privacy Policy have sign-up versions: " + key);
            }
            if (!seenKeys.add(key)) {
                throw new DataValidationException("Duplicate legal document: " + key);
            }
            LegalDocumentEntry previous = settings.getDocuments().get(key);
            LegalDocumentEntry entry = new LegalDocumentEntry();
            entry.setLastRevision(previous != null ? previous.getLastRevision() : 0);
            if (update.isReset()) {
                texts.remove(key);
            } else if (StringUtils.isBlank(update.getText())) {
                throw new DataValidationException("Sign-up version text is required: " + key);
            } else {
                String text = sanitizeText(update.getText(), key);
                ResolvedLegalDocument above = base.get(key);
                String title = titleOf(update.getTitle(), above != null ? above.getTitle() : null, false);
                entry.setContent(nextContent(entry, previous, title, LegalDocumentsSanitizer.hash(text), update.isRequireAgain(), now, updatedBy));
                texts.put(key, text);
            }
            settings.getDocuments().put(key, entry);
        }
        saveRow(tenantId, null, WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP, JacksonUtil.valueToTree(settings));
        if (texts.isEmpty()) {
            whiteLabelingService.deleteWhiteLabeling(tenantId, null, WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP_TEXT);
        } else {
            saveRow(tenantId, null, WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP_TEXT, JacksonUtil.valueToTree(texts));
        }
        return settings;
    }

    @Override
    public void markSignUpCustomer(TenantId tenantId, CustomerId customerId) {
        saveRow(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP, JacksonUtil.valueToTree(LegalSignUpSettings.ofChannel(LegalSignUpSettings.WEB_CHANNEL)));
    }

    // upper bound for admin warnings: ignores lower providers that replace the documents
    @Override
    public long countAffectedUsers(TenantId tenantId, CustomerId customerId) {
        if (tenantId.isSysTenantId()) {
            return userDao.countByAuthorities(List.of(Authority.TENANT_ADMIN, Authority.CUSTOMER_USER));
        }
        if (customerId == null || customerId.isNullUid()) {
            return userDao.countByTenantIdAndAuthority(tenantId, Authority.CUSTOMER_USER);
        }
        return userDao.countSubCustomerUsers(tenantId, customerId);
    }

    /**
     * Levels without white labeling are present with null settings.
     * The resolver decides which level's documents count.
     *
     * @param signUp for the tenant's own clients (customerId == null): use the tenant's sign-up versions of the main documents.
     *               Below a customer it follows the sign-up mark of the top-level customer.
     */
    private List<Level> countedChain(TenantId tenantId, CustomerId customerId, boolean signUp) {
        List<Level> chain = new ArrayList<>();
        chain.add(new Level(TenantId.SYS_TENANT_ID, null, findSettingsIfAny(TenantId.SYS_TENANT_ID, null)));
        if (tenantId.isSysTenantId()) {
            return chain;
        }
        boolean licensed = isLicensed(tenantId);
        List<CustomerId> customers = customerId != null ? ancestorsAndSelf(tenantId, customerId) : List.of();
        boolean useSignUp = customerId != null ? !customers.isEmpty() && isSignUpCustomer(tenantId, customers.get(0)) : signUp;
        boolean tenantCounts = counts(licensed, tenantId, null);
        chain.add(new Level(tenantId, null, tenantCounts ? findSettingsIfAny(tenantId, null) : null,
                tenantCounts && useSignUp ? findSignUpSettings(tenantId).getDocuments() : null));
        for (CustomerId id : customers) {
            chain.add(new Level(tenantId, id, countedSettings(licensed, tenantId, id)));
        }
        return chain;
    }

    private LegalDocumentsSettings countedSettings(boolean licensed, TenantId tenantId, CustomerId customerId) {
        return counts(licensed, tenantId, customerId) ? findSettingsIfAny(tenantId, customerId) : null;
    }

    private boolean counts(boolean licensed, TenantId tenantId, CustomerId customerId) {
        return licensed && whiteLabelingService.isWhiteLabelingAllowed(tenantId, customerId);
    }

    private boolean isSignUpCustomer(TenantId tenantId, CustomerId customerId) {
        JsonNode marker = findRow(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS_SIGN_UP);
        return marker != null && LegalSignUpSettings.WEB_CHANNEL.equals(marker.path("channel").asText(null));
    }

    private List<CustomerId> ancestorsAndSelf(TenantId tenantId, CustomerId customerId) {
        List<CustomerId> result = new ArrayList<>();
        CustomerId current = customerId;
        while (current != null && !current.isNullUid() && result.size() < MAX_CUSTOMER_DEPTH) {
            result.add(current);
            Customer customer = customerService.findCustomerById(tenantId, current);
            current = customer != null && customer.isSubCustomer() ? customer.getParentCustomerId() : null;
        }
        Collections.reverse(result);
        return result;
    }

    private boolean isLicensed(TenantId tenantId) {
        try {
            return subscriptionService.whiteLabelingEnabled(tenantId);
        } catch (Exception e) {
            log.warn("[{}] Failed to check the white labeling licence for legal documents", tenantId, e);
            return false;
        }
    }

    private LegalDocumentsSettings findSettingsIfAny(TenantId tenantId, CustomerId customerId) {
        JsonNode settings = findRow(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS);
        return settings != null ? JacksonUtil.treeToValue(settings, LegalDocumentsSettings.class) : null;
    }

    private JsonNode findRow(TenantId tenantId, CustomerId customerId, WhiteLabelingType type) {
        WhiteLabeling row = whiteLabelingService.findByEntityId(tenantId, customerId, type);
        return row != null ? row.getSettings() : null;
    }

    private void persist(TenantId tenantId, CustomerId customerId, LegalDocumentsSettings settings, Map<String, String> texts) {
        // an own set without documents is kept: the level still replaces the documents above
        if (!settings.usesOwnDocuments() && settings.getDocuments().isEmpty()) {
            deleteSettings(tenantId, customerId);
            return;
        }
        saveRow(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS, JacksonUtil.valueToTree(settings));
        if (texts.isEmpty()) {
            whiteLabelingService.deleteWhiteLabeling(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS_TEXT);
        } else {
            saveRow(tenantId, customerId, WhiteLabelingType.LEGAL_DOCUMENTS_TEXT, JacksonUtil.valueToTree(texts));
        }
    }

    private void saveRow(TenantId tenantId, CustomerId customerId, WhiteLabelingType type, JsonNode settings) {
        WhiteLabeling row = new WhiteLabeling();
        row.setTenantId(tenantId);
        row.setCustomerId(customerId);
        row.setType(type);
        row.setSettings(settings);
        whiteLabelingService.saveWhiteLabeling(tenantId, row);
    }

    private static LegalDocumentContentInfo nextContent(LegalDocumentEntry entry, LegalDocumentEntry previous, String title, String hash,
                                                        boolean requireAgain, long now, UserId updatedBy) {
        LegalDocumentContentInfo previousContent = previous != null ? previous.getContent() : null;
        int revision;
        if (previousContent == null || requireAgain) {
            revision = entry.getLastRevision() + 1;
            entry.setLastRevision(revision);
        } else {
            revision = previousContent.getRevision();
        }
        if (previousContent != null && revision == previousContent.getRevision()
                && hash.equals(previousContent.getHash()) && Objects.equals(title, previousContent.getTitle())) {
            return previousContent;
        }
        return new LegalDocumentContentInfo(title, revision, hash, now, updatedBy != null ? updatedBy.getId() : null);
    }

    // without a title of their own, Terms of Use and Privacy Policy keep the title from above or the translated default
    private static String titleOf(String title, String inheritedTitle, boolean required) {
        if (StringUtils.isBlank(title)) {
            if (inheritedTitle != null || !required) {
                return inheritedTitle;
            }
        }
        return LegalDocumentsSanitizer.validateTitle(title);
    }

    private static String sanitizeText(String rawText, String key) {
        String text = LegalDocumentsSanitizer.sanitizeText(rawText);
        if (StringUtils.isBlank(text)) {
            throw new DataValidationException("Legal document text is empty after removing unsupported content: " + key);
        }
        if (text.length() > MAX_TEXT_LENGTH) {
            throw new DataValidationException("Legal document text is longer than " + MAX_TEXT_LENGTH + " characters: " + key);
        }
        return text;
    }

    private static void validateLimits(int ownAdditional, Map<String, String> texts) {
        if (ownAdditional > MAX_OWN_ADDITIONAL_DOCUMENTS) {
            throw new DataValidationException("At most " + MAX_OWN_ADDITIONAL_DOCUMENTS + " additional agreements can be defined on one level");
        }
        int total = texts.values().stream().mapToInt(String::length).sum();
        if (total > MAX_TOTAL_TEXT_LENGTH) {
            throw new DataValidationException("Legal documents texts are longer than " + MAX_TOTAL_TEXT_LENGTH + " characters in total");
        }
    }

    private static String generateKey(Set<String> existing, Set<String> inherited, Set<String> used) {
        while (true) {
            StringBuilder sb = new StringBuilder("d_");
            for (int i = 0; i < 16; i++) {
                sb.append(KEY_ALPHABET.charAt(RANDOM.nextInt(KEY_ALPHABET.length())));
            }
            String key = sb.toString();
            if (!existing.contains(key) && !inherited.contains(key) && !used.contains(key)) {
                return key;
            }
        }
    }

}
