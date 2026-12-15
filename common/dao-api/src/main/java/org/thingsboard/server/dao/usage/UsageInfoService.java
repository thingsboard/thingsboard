// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.dao.usage;

import org.thingsboard.server.common.data.UsageInfo;
import org.thingsboard.server.common.data.id.TenantId;

public interface UsageInfoService {

    UsageInfo getUsageInfo(TenantId tenantId);

    /**
     * The tenant's AI credits left in the current billing period, as on the API usage page, never below 0;
     * {@code null} when the tenant profile sets no AI credits limit.
     */
    Long getAiCreditsLeft(TenantId tenantId);

}
