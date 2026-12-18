// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.dao.service.validator;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.thingsboard.common.util.SsrfProtectionValidator;
import org.thingsboard.server.common.data.ai.AiModel;
import org.thingsboard.server.common.data.ai.provider.AiProviderConfig;
import org.thingsboard.server.common.data.ai.provider.AzureOpenAiProviderConfig;
import org.thingsboard.server.common.data.ai.provider.OllamaProviderConfig;
import org.thingsboard.server.common.data.ai.provider.OpenAiProviderConfig;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.ai.AiModelDao;
import org.thingsboard.server.dao.service.DataValidator;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.exception.DataValidationException;

import java.net.URI;
import java.util.Optional;

@Component
@RequiredArgsConstructor
class AiModelDataValidator extends DataValidator<AiModel> {

    private final TenantService tenantService;
    private final AiModelDao aiModelDao;

    @Override
    protected AiModel validateUpdate(TenantId tenantId, AiModel model) {
        Optional<AiModel> existing = aiModelDao.findByTenantIdAndId(tenantId, model.getId());
        if (existing.isEmpty()) {
            throw new DataValidationException("Cannot update non-existent AI model!");
        }
        return existing.get();
    }

    @Override
    protected void validateDataImpl(TenantId tenantId, AiModel model) {
        // ID validation
        if (model.getId() != null) {
            if (model.getUuidId() == null) {
                throw new DataValidationException("AI model UUID should be specified!");
            }
            if (model.getId().isNullUid()) {
                throw new DataValidationException("AI model UUID must not be the reserved null value!");
            }
        }

        // tenant ID validation
        if (model.getTenantId() == null || model.getTenantId().getId() == null) {
            throw new DataValidationException("AI model should be assigned to tenant!");
        }
        if (model.getTenantId().isSysTenantId()) {
            throw new DataValidationException("AI model cannot be assigned to the system tenant!");
        }
        if (!tenantService.tenantExists(tenantId)) {
            throw new DataValidationException("AI model reference a non-existent tenant!");
        }

        // provider URL SSRF validation
        if (model.getConfiguration() != null) {
            AiProviderConfig providerConfig = model.getConfiguration().providerConfig();
            String url = null;
            if (providerConfig instanceof OpenAiProviderConfig c) {
                url = c.baseUrl();
            } else if (providerConfig instanceof AzureOpenAiProviderConfig c) {
                url = c.endpoint();
            } else if (providerConfig instanceof OllamaProviderConfig c) {
                url = c.baseUrl();
            }
            // a URL that uses a Secret storage reference (e.g. https://user:${secret:pass;type:TEXT}@host) can't be parsed
            // before the secrets are replaced: it is validated at use, after replacement (Langchain4jChatModelConfigurerImpl)
            if (url != null && !url.contains("${secret:")) {
                try {
                    SsrfProtectionValidator.validateUri(URI.create(url));
                } catch (Exception e) {
                    throw new DataValidationException("AI model provider URL is not allowed: " + e.getMessage());
                }
            }
        }
    }

}
