// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.secret;

import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.secret.PlainTextCredentialFinding;

import java.util.List;

public interface PlainTextCredentialsDao {

    /**
     * Finds credentials saved as plain text in fields of the tenant that support Secret storage.
     * Returns locations only, never the values.
     *
     * @param tenantId               tenant, or {@link TenantId#SYS_TENANT_ID} for system settings
     * @param integrationSecretPaths {@code <INTEGRATION_TYPE>:$.<path>} of integration fields that are secrets
     * @param timeoutMs              timeout of each source query, 0 for none
     */
    List<PlainTextCredentialFinding> findPlainTextCredentials(TenantId tenantId, String[] integrationSecretPaths, long timeoutMs);

}
