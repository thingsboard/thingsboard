// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.controller;

import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.cache.limits.RateLimitService;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.exception.ThingsboardErrorCode;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.legal.AcceptedLegalDocument;
import org.thingsboard.server.common.data.legal.LegalDocumentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentsConfig;
import org.thingsboard.server.common.data.legal.LegalDocumentsInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentContentInfo;
import org.thingsboard.server.common.data.legal.LegalDocumentEntry;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.SignUpLegalDocument;
import org.thingsboard.server.common.data.legal.SignUpLegalDocumentUpdate;
import org.thingsboard.server.common.data.legal.SignUpLegalDocumentsConfig;
import org.thingsboard.server.common.data.limit.LimitedApi;
import org.thingsboard.server.common.data.mobile.bundle.MobileAppBundle;
import org.thingsboard.server.common.data.oauth2.PlatformType;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.security.Authority;
import org.thingsboard.server.common.data.security.model.JwtPair;
import org.thingsboard.server.common.data.selfregistration.SelfRegistrationParams;
import org.thingsboard.server.common.data.selfregistration.WebSelfRegistrationParams;
import org.thingsboard.server.common.data.wl.WhiteLabeling;
import org.thingsboard.server.config.annotations.ApiOperation;
import org.thingsboard.server.dao.legal.LegalDocumentsResolver;
import org.thingsboard.server.dao.legal.LegalDocumentsService;
import org.thingsboard.server.dao.legal.LegalDocumentsService.ProviderLevel;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.security.auth.legal.LegalAcceptanceService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.model.token.JwtTokenFactory;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.PRIVACY_POLICY;
import static org.thingsboard.server.common.data.legal.LegalDocumentsSettings.TERMS_OF_USE;
import static org.thingsboard.server.common.data.wl.WhiteLabelingType.SELF_REGISTRATION;
import static org.thingsboard.server.controller.ControllerConstants.CUSTOMER_ID_PARAM_DESCRIPTION;
import static org.thingsboard.server.controller.ControllerConstants.NEW_LINE;

@RestController
@TbCoreComponent
@RequestMapping("/api")
@RequiredArgsConstructor
public class LegalDocumentsController extends BaseController {

    private static final String ACCEPTANCE_TOKEN_NOTE = NEW_LINE + "To make a request to this endpoint, you need an access token with the scope of LEGAL_ACCEPTANCE_TOKEN, " +
            "which is issued instead of the regular token pair while the user has legal documents to accept.";

    private final LegalDocumentsService legalDocumentsService;
    private final LegalAcceptanceService legalAcceptanceService;
    private final JwtTokenFactory tokenFactory;
    private final RateLimitService rateLimitService;

    @Value("${server.rest.rate_limits.legal_documents_acceptance_per_user:10:60}")
    private String acceptanceRateLimit;

    @ApiOperation(value = "Get legal documents configuration (getLegalDocumentsConfig)",
            notes = "Returns the legal documents configured on the level of the current user (system, tenant or customer), " +
                    "their texts and the documents inherited from the levels above. " +
                    "Tenant administrators may pass a customer id to load the configuration of that customer.")
    @PreAuthorize("hasAnyAuthority('SYS_ADMIN', 'TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/whiteLabel/legalDocuments")
    public LegalDocumentsConfig getLegalDocumentsConfig(@Parameter(description = CUSTOMER_ID_PARAM_DESCRIPTION)
                                                        @RequestParam(required = false) String customerId) throws ThingsboardException {
        ProviderLevel level = getLevel(customerId, Operation.READ);
        return getConfig(level);
    }

    @ApiOperation(value = "Get inherited legal document text (getInheritedLegalDocument)",
            notes = "Returns the text of a document inherited from the levels above, to view it or to copy it into the level's own documents.")
    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/whiteLabel/legalDocuments/inherited/{key}")
    public LegalDocumentInfo getInheritedLegalDocument(@PathVariable String key,
                                                       @Parameter(description = CUSTOMER_ID_PARAM_DESCRIPTION)
                                                       @RequestParam(required = false) String customerId) throws ThingsboardException {
        ProviderLevel level = getLevel(customerId, Operation.READ);
        return checkNotNull(legalDocumentsService.resolveInheritedFor(level.tenantId(), level.customerId()).getDocuments().stream()
                .filter(document -> document.getKey().equals(key))
                .findFirst()
                .map(document -> {
                    LegalDocumentInfo info = LegalDocumentInfo.of(document);
                    info.setText(legalDocumentsService.findText(level.tenantId(), document));
                    return info;
                }), "Legal document [" + key + "] is not found");
    }

    @ApiOperation(value = "Count users affected by legal documents (countLegalDocumentsAffectedUsers)",
            notes = "Returns how many users below the level at most are asked to accept its documents. " +
                    "Used for warnings before enabling documents or requiring users to accept them again.")
    @PreAuthorize("hasAnyAuthority('SYS_ADMIN', 'TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/whiteLabel/legalDocuments/affectedUsers")
    public long countLegalDocumentsAffectedUsers(@Parameter(description = CUSTOMER_ID_PARAM_DESCRIPTION)
                                                 @RequestParam(required = false) String customerId) throws ThingsboardException {
        ProviderLevel level = getLevel(customerId, Operation.READ);
        return legalDocumentsService.countAffectedUsers(level.tenantId(), level.customerId());
    }

    @ApiOperation(value = "Save legal documents configuration (saveLegalDocumentsConfig)",
            notes = "Saves the legal documents of the level of the current user (system, tenant or customer). " +
                    "Documents left out of the request are reset (Terms of Use, Privacy Policy) or removed (additional agreements). " +
                    "Tenant administrators may pass a customer id to save the configuration of that customer.")
    @PreAuthorize("hasAnyAuthority('SYS_ADMIN', 'TENANT_ADMIN', 'CUSTOMER_USER')")
    @PostMapping("/whiteLabel/legalDocuments")
    public LegalDocumentsConfig saveLegalDocumentsConfig(@RequestBody LegalDocumentsUpdateRequest request,
                                                         @Parameter(description = CUSTOMER_ID_PARAM_DESCRIPTION)
                                                         @RequestParam(required = false) String customerId) throws ThingsboardException {
        ProviderLevel level = getLevel(customerId, Operation.WRITE);
        if (!level.tenantId().isSysTenantId()) {
            subscriptionService.whiteLabelingAllowed(level.tenantId());
        }
        legalDocumentsService.saveSettings(level.tenantId(), level.customerId(), request, getCurrentUser().getId());
        return getConfig(level);
    }

    @ApiOperation(value = "Get legal documents to accept (getPendingLegalDocuments)",
            notes = "Returns the legal documents the current user has to accept to get the regular token pair." + ACCEPTANCE_TOKEN_NOTE)
    @PreAuthorize("hasAuthority('LEGAL_ACCEPTANCE_TOKEN')")
    @GetMapping("/auth/legal/pending")
    public LegalDocumentsInfo getPendingLegalDocuments() throws ThingsboardException {
        return legalAcceptanceService.getPendingDocuments(getUser());
    }

    @ApiOperation(value = "Get legal document text to accept (getPendingLegalDocument)",
            notes = "Returns the text of a legal document the current user has to accept." + ACCEPTANCE_TOKEN_NOTE)
    @PreAuthorize("hasAuthority('LEGAL_ACCEPTANCE_TOKEN')")
    @GetMapping("/auth/legal/pending/{key}")
    public LegalDocumentInfo getPendingLegalDocument(@PathVariable String key) throws ThingsboardException {
        return checkDocument(legalAcceptanceService.getUserDocumentText(getUser(), key), key);
    }

    @ApiOperation(value = "Accept legal documents (acceptLegalDocuments)",
            notes = "Records that the current user accepted the pending legal documents and returns the regular token pair. " +
                    "The request lists every pending document as it was shown to the user (key, source, revision and hash). " +
                    "Returns 409 Conflict if the documents have changed since: load them again and ask the user to accept them." +
                    ACCEPTANCE_TOKEN_NOTE)
    @PreAuthorize("hasAuthority('LEGAL_ACCEPTANCE_TOKEN')")
    @PostMapping("/auth/legal/accept")
    public JwtPair acceptLegalDocuments(@RequestBody(required = false) List<AcceptedLegalDocument> documents) throws ThingsboardException {
        SecurityUser securityUser = getCurrentUser();
        checkAcceptanceRateLimit(securityUser.getId());
        User user = getUser();
        legalAcceptanceService.accept(user, documents != null ? documents : List.of());
        return tokenFactory.createTokenPair(new SecurityUser(user, true, securityUser.getUserPrincipal(), getMergedUserPermissions(user, false)));
    }

    @ApiOperation(value = "Decline legal documents (declineLegalDocuments)",
            notes = "Records in the audit log that the current user declined the pending legal documents. The client then logs the user out." +
                    ACCEPTANCE_TOKEN_NOTE)
    @PreAuthorize("hasAuthority('LEGAL_ACCEPTANCE_TOKEN')")
    @PostMapping("/auth/legal/decline")
    public void declineLegalDocuments() throws ThingsboardException {
        checkAcceptanceRateLimit(getCurrentUser().getId());
        legalAcceptanceService.decline(getUser());
    }

    @ApiOperation(value = "Get legal documents of the current user (getUserLegalDocuments)",
            notes = "Returns the legal documents the current user has to accept, with the date each one was accepted.")
    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/user/legal/documents")
    public LegalDocumentsInfo getUserLegalDocuments() throws ThingsboardException {
        return legalAcceptanceService.getUserDocuments(getUserWithCredentials());
    }

    @ApiOperation(value = "Get legal document text of the current user (getUserLegalDocument)",
            notes = "Returns the text of a legal document the current user has to accept.")
    @PreAuthorize("hasAnyAuthority('TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/user/legal/documents/{key}")
    public LegalDocumentInfo getUserLegalDocument(@PathVariable String key) throws ThingsboardException {
        return checkDocument(legalAcceptanceService.getUserDocumentText(getUserWithCredentials(), key), key);
    }

    @ApiOperation(value = "Get legal documents acceptance of a user (getUserLegalAcceptance)",
            notes = "Returns the legal documents the user has to accept, with the date each one was accepted.")
    @PreAuthorize("hasAnyAuthority('SYS_ADMIN', 'TENANT_ADMIN', 'CUSTOMER_USER')")
    @GetMapping("/user/{userId}/legal/acceptance")
    public LegalDocumentsInfo getUserLegalAcceptance(@PathVariable String userId) throws ThingsboardException {
        checkParameter("userId", userId);
        User user = checkUserId(new UserId(toUUID(userId)), Operation.READ);
        return legalAcceptanceService.getUserDocuments(user);
    }

    @ApiOperation(value = "Get legal documents for the sign-up form (getSignUpLegalDocuments)",
            notes = "Returns the legal documents a new user accepts on the sign-up form of the domain from the request " +
                    "(or of the mobile application). Available for non-authorized users. " +
                    "When 'active' is false, the sign-up form shows the Terms of Use and Privacy Policy of the self-registration settings.")
    @GetMapping("/noauth/selfRegistration/legalDocuments")
    public LegalDocumentsInfo getSignUpLegalDocuments(@RequestParam(required = false) String pkgName,
                                                      @Parameter(description = "Platform type", schema = @Schema(allowableValues = {"ANDROID", "IOS"}))
                                                      @RequestParam(required = false) PlatformType platform,
                                                      HttpServletRequest request) {
        TenantId tenantId = findSelfRegistrationTenant(pkgName, platform, request);
        return tenantId != null ? legalAcceptanceService.getSignUpDocuments(tenantId, !StringUtils.isEmpty(pkgName)) : LegalDocumentsInfo.inactive();
    }

    @ApiOperation(value = "Get legal document text for the sign-up form (getSignUpLegalDocument)",
            notes = "Returns the text of a legal document from the sign-up form. Available for non-authorized users.")
    @GetMapping("/noauth/selfRegistration/legalDocuments/{key}")
    public LegalDocumentInfo getSignUpLegalDocument(@PathVariable String key,
                                                    @RequestParam(required = false) String pkgName,
                                                    @Parameter(description = "Platform type", schema = @Schema(allowableValues = {"ANDROID", "IOS"}))
                                                    @RequestParam(required = false) PlatformType platform,
                                                    HttpServletRequest request) throws ThingsboardException {
        TenantId tenantId = findSelfRegistrationTenant(pkgName, platform, request);
        return checkDocument(tenantId != null ? legalAcceptanceService.getSignUpDocumentText(tenantId, key, !StringUtils.isEmpty(pkgName)) : null, key);
    }

    @ApiOperation(value = "Get the legal documents of the sign-up page (getSignUpLegalDocumentsConfig)",
            notes = "Returns the Terms of Use and Privacy Policy of the tenant's web sign-up page: the Legal documents version and, " +
                    "if the tenant customized it for the sign-up page, the sign-up version. Customers created by the web sign-up " +
                    "accept the sign-up version, also when they sign in later.")
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @GetMapping("/whiteLabel/legalDocuments/signUp")
    public SignUpLegalDocumentsConfig getSignUpLegalDocumentsConfig() throws ThingsboardException {
        return getSignUpConfig(getSignUpTenant(Operation.READ));
    }

    @ApiOperation(value = "Get a legal document text of the sign-up page (getSignUpLegalDocumentText)",
            notes = "Returns the raw text of the Legal documents version, or of the sign-up version when 'signUpVersion' is true.")
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @GetMapping("/whiteLabel/legalDocuments/signUp/{key}")
    public LegalDocumentInfo getSignUpLegalDocumentText(@PathVariable String key,
                                                        @Parameter(description = "Return the sign-up version instead of the Legal documents version")
                                                        @RequestParam(required = false, defaultValue = "false") boolean signUpVersion) throws ThingsboardException {
        TenantId tenantId = getSignUpTenant(Operation.READ);
        if (signUpVersion) {
            LegalDocumentEntry entry = legalDocumentsService.findSignUpSettings(tenantId).getDocuments().get(key);
            LegalDocumentContentInfo content = checkNotNull(entry != null ? entry.getContent() : null, "Sign-up version of [" + key + "] is not found");
            return LegalDocumentInfo.builder().key(key).title(content.getTitle()).source(LegalDocumentsResolver.signUpSourceOf(tenantId))
                    .revision(content.getRevision()).hash(content.getHash()).text(legalDocumentsService.findSignUpTexts(tenantId).get(key)).build();
        }
        ResolvedLegalDocument document = checkNotNull(findSignUpBaseDocuments(tenantId).get(key), "Legal document [" + key + "] is not found");
        LegalDocumentInfo info = LegalDocumentInfo.of(document);
        info.setText(legalDocumentsService.findText(tenantId, document));
        return info;
    }

    @ApiOperation(value = "Save the sign-up versions of legal documents (saveSignUpLegalDocuments)",
            notes = "Customizes the Terms of Use or Privacy Policy for the web sign-up page only, without changing the Legal documents. " +
                    "Only the documents in the request change; 'reset' removes the sign-up version.")
    @PreAuthorize("hasAuthority('TENANT_ADMIN')")
    @PostMapping("/whiteLabel/legalDocuments/signUp")
    public SignUpLegalDocumentsConfig saveSignUpLegalDocuments(@RequestBody List<SignUpLegalDocumentUpdate> updates) throws ThingsboardException {
        TenantId tenantId = getSignUpTenant(Operation.WRITE);
        subscriptionService.whiteLabelingAllowed(tenantId);
        legalDocumentsService.saveSignUpDocuments(tenantId, updates, getCurrentUser().getId());
        return getSignUpConfig(tenantId);
    }

    private ProviderLevel getLevel(String strCustomerId, Operation operation) throws ThingsboardException {
        SecurityUser currentUser = getCurrentUser();
        accessControlService.checkPermission(currentUser, Resource.WHITE_LABELING, operation);
        if (currentUser.getAuthority() == Authority.SYS_ADMIN) {
            return ProviderLevel.SYSTEM;
        }
        if (currentUser.getAuthority() == Authority.TENANT_ADMIN) {
            if (StringUtils.isEmpty(strCustomerId)) {
                return new ProviderLevel(currentUser.getTenantId(), null);
            }
            CustomerId customerId = new CustomerId(toUUID(strCustomerId));
            checkCustomerId(customerId, operation);
            return new ProviderLevel(currentUser.getTenantId(), customerId);
        }
        return new ProviderLevel(currentUser.getTenantId(), currentUser.getCustomerId());
    }

    private TenantId getSignUpTenant(Operation operation) throws ThingsboardException {
        SecurityUser currentUser = getCurrentUser();
        accessControlService.checkPermission(currentUser, Resource.WHITE_LABELING, operation);
        return currentUser.getTenantId();
    }

    private SignUpLegalDocumentsConfig getSignUpConfig(TenantId tenantId) {
        Map<String, ResolvedLegalDocument> base = findSignUpBaseDocuments(tenantId);
        Map<String, LegalDocumentEntry> signUp = legalDocumentsService.findSignUpSettings(tenantId).getDocuments();
        List<SignUpLegalDocument> documents = List.of(TERMS_OF_USE, PRIVACY_POLICY).stream()
                .map(key -> new SignUpLegalDocument(key, base.get(key), signUp.get(key) != null ? signUp.get(key).getContent() : null))
                .toList();
        return new SignUpLegalDocumentsConfig(legalAcceptanceService.isSignUpActive(tenantId), documents);
    }

    private Map<String, ResolvedLegalDocument> findSignUpBaseDocuments(TenantId tenantId) {
        return legalDocumentsService.resolveForClientsOf(tenantId, null).getRequiredDocuments().stream()
                .collect(Collectors.toMap(ResolvedLegalDocument::getKey, Function.identity()));
    }

    private LegalDocumentsConfig getConfig(ProviderLevel level) {
        return new LegalDocumentsConfig(legalDocumentsService.findSettings(level.tenantId(), level.customerId()),
                legalDocumentsService.findTexts(level.tenantId(), level.customerId()),
                legalDocumentsService.resolveInheritedFor(level.tenantId(), level.customerId()));
    }

    private User getUser() throws ThingsboardException {
        SecurityUser securityUser = getCurrentUser();
        return checkNotNull(userService.findUserById(securityUser.getTenantId(), securityUser.getId()));
    }

    private User getUserWithCredentials() throws ThingsboardException {
        // public sessions are customer users without a user of their own
        if (getCurrentUser().getUserPrincipal().getType() != UserPrincipal.Type.USER_NAME) {
            throw new ThingsboardException("Legal documents are available only to signed-in users", ThingsboardErrorCode.PERMISSION_DENIED);
        }
        return getUser();
    }

    private LegalDocumentInfo checkDocument(LegalDocumentInfo document, String key) throws ThingsboardException {
        if (document == null) {
            throw new ThingsboardException("Legal document [" + key + "] is not found", ThingsboardErrorCode.ITEM_NOT_FOUND);
        }
        return document;
    }

    private void checkAcceptanceRateLimit(UserId userId) throws ThingsboardException {
        if (!rateLimitService.checkRateLimit(LimitedApi.LEGAL_DOCUMENTS_ACCEPTANCE, userId, acceptanceRateLimit)) {
            throw new ThingsboardException("Too many requests", ThingsboardErrorCode.TOO_MANY_REQUESTS);
        }
    }

    private TenantId findSelfRegistrationTenant(String pkgName, PlatformType platform, HttpServletRequest request) {
        if (!StringUtils.isEmpty(pkgName)) {
            if (platform == null) {
                return null;
            }
            MobileAppBundle bundle = mobileAppBundleService.findMobileAppBundleByPkgNameAndPlatform(TenantId.SYS_TENANT_ID, pkgName, platform, false);
            return bundle != null && isSelfRegistrationEnabled(bundle.getSelfRegistrationParams()) ? bundle.getTenantId() : null;
        }
        WhiteLabeling whiteLabeling = whiteLabelingService.findWhiteLabelingByDomainAndType(request.getServerName(), SELF_REGISTRATION);
        if (whiteLabeling == null || whiteLabeling.getSettings() == null) {
            return null;
        }
        WebSelfRegistrationParams params = JacksonUtil.treeToValue(whiteLabeling.getSettings(), WebSelfRegistrationParams.class);
        return isSelfRegistrationEnabled(params) ? whiteLabeling.getTenantId() : null;
    }

    private static boolean isSelfRegistrationEnabled(SelfRegistrationParams params) {
        return params != null && !Boolean.FALSE.equals(params.getEnabled());
    }

}
