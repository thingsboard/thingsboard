// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.device;

import lombok.NonNull;
import org.thingsboard.server.common.data.id.TenantId;

import java.io.Serializable;
import java.util.UUID;

import static java.util.Objects.requireNonNull;

record DeviceCertificateRevocationCacheKey(UUID tenantId, String certificateTbsHash) implements Serializable {

    DeviceCertificateRevocationCacheKey {
        requireNonNull(tenantId);
        requireNonNull(certificateTbsHash);
    }

    static DeviceCertificateRevocationCacheKey of(TenantId tenantId, String certificateTbsHash) {
        return new DeviceCertificateRevocationCacheKey(tenantId.getId(), certificateTbsHash);
    }

    @NonNull
    @Override
    public String toString() {
        return tenantId + "_" + certificateTbsHash;
    }

}
