// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.legal;

import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.legal.LegalConsentChannel;
import org.thingsboard.server.common.data.legal.LegalConsentEntry;
import org.thingsboard.server.common.data.legal.ResolvedLegalDocument;

import java.util.List;
import java.util.Map;

public interface LegalConsentService {

    Map<String, LegalConsentEntry> findConsent(TenantId tenantId, UserId userId);

    List<ResolvedLegalDocument> findPendingDocuments(User user);

    void recordAcceptance(User user, List<ResolvedLegalDocument> accepted, LegalConsentChannel channel);

}
