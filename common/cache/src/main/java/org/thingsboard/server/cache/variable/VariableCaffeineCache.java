// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.cache.variable;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Service;
import org.thingsboard.server.cache.CaffeineTbTransactionalCache;
import org.thingsboard.server.common.data.CacheConstants;
import org.thingsboard.server.common.data.id.TenantId;

import java.util.HashMap;

/**
 * Per-tenant cache of all variable values (name to value).
 */
@ConditionalOnProperty(prefix = "cache", value = "type", havingValue = "caffeine", matchIfMissing = true)
@Service("VariableCache")
public class VariableCaffeineCache extends CaffeineTbTransactionalCache<TenantId, HashMap<String, String>> {

    public VariableCaffeineCache(CacheManager cacheManager) {
        super(cacheManager, CacheConstants.VARIABLES_CACHE);
    }

}
