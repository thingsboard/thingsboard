// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.solutions;

import jakarta.servlet.http.HttpServletRequest;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.iot_hub.SolutionTemplateInstalledItemDescriptor;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.solutions.data.solution.SolutionInstallResponse;

import java.util.UUID;

public interface SolutionService {

    /**
     * Throws what would stop the install before anything is created. Checks Trendz only.
     */
    void checkInstallAllowed(SecurityUser user, TenantId tenantId, byte[] zipData) throws Exception;

    SolutionInstallResponse installSolution(SecurityUser user, TenantId tenantId, UUID itemId, byte[] zipData, HttpServletRequest request) throws Exception;

    void deleteSolution(TenantId tenantId, UUID itemId, SolutionTemplateInstalledItemDescriptor descriptor, SecurityUser user) throws ThingsboardException;

    SolutionInstallResponse upgradeSolution(SecurityUser user, TenantId tenantId, UUID itemId, SolutionTemplateInstalledItemDescriptor descriptor, byte[] zipData, HttpServletRequest request) throws Exception;

}
