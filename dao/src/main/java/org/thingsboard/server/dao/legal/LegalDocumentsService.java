// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.legal.LegalDocumentsSettings;
import org.thingsboard.server.common.data.legal.LegalDocumentsUpdateRequest;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocuments;

import java.util.Map;

public interface LegalDocumentsService {

    LegalDocumentsSettings findSettings(TenantId tenantId, CustomerId customerId);

    Map<String, String> findTexts(TenantId tenantId, CustomerId customerId);

    LegalDocumentsSettings saveSettings(TenantId tenantId, CustomerId customerId, LegalDocumentsUpdateRequest request, UserId updatedBy);

    void deleteSettings(TenantId tenantId, CustomerId customerId);

    ResolvedLegalDocuments resolveForUser(User user);

    ResolvedLegalDocuments resolveForClientsOf(TenantId tenantId, CustomerId customerId);

    ResolvedLegalDocuments resolveInheritedFor(TenantId tenantId, CustomerId customerId);

    ProviderLevel findProviderLevel(User user);

    String getAppTitle(ProviderLevel providerLevel);

    String findText(TenantId tenantId, ResolvedLegalDocument document);

    String findRenderedText(TenantId tenantId, ResolvedLegalDocument document, String appTitle);

    long countAffectedUsers(TenantId tenantId, CustomerId customerId, boolean directOnly);

    record ProviderLevel(TenantId tenantId, CustomerId customerId) {

        public static final ProviderLevel SYSTEM = new ProviderLevel(TenantId.SYS_TENANT_ID, null);

    }

}
