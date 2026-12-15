// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.dao.service.validator;

import lombok.AllArgsConstructor;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.edge.Edge;
import org.thingsboard.server.common.data.edge.EdgeProfile;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.customer.CustomerDao;
import org.thingsboard.server.dao.edge.EdgeDao;
import org.thingsboard.server.dao.edge.EdgeProfileDao;
import org.thingsboard.server.dao.service.DataValidator;
import org.thingsboard.server.dao.subscription.SubscriptionService;
import org.thingsboard.server.dao.tenant.TenantService;
import org.thingsboard.server.exception.DataValidationException;

import static org.thingsboard.server.dao.model.ModelConstants.NULL_UUID;

@Component
@AllArgsConstructor
public class EdgeDataValidator extends DataValidator<Edge> {

    private final EdgeDao edgeDao;
    private final TenantService tenantService;
    private final CustomerDao customerDao;
    private final EdgeProfileDao edgeProfileDao;

    @Lazy
    private final SubscriptionService subscriptionService;

    @Override
    protected void validateCreate(TenantId tenantId, Edge edge) {
        subscriptionService.createEdgeAllowed(edge.getTenantId());
        validateNumberOfEntitiesPerTenant(tenantId, EntityType.EDGE);
    }

    @Override
    protected Edge validateUpdate(TenantId tenantId, Edge edge) {
        Edge old = edgeDao.findById(edge.getTenantId(), edge.getId().getId());
        if (old == null) {
            throw new DataValidationException("Can't update non existing edge!");
        }
        if (!old.getTenantId().equals(edge.getTenantId())) {
            throw new DataValidationException("Can't update edge tenant id!");
        }
        return old;
    }

    @Override
    protected void validateDataImpl(TenantId tenantId, Edge edge) {
        validateString("Edge name", edge.getName());
        validateString("Edge type", edge.getType());
        if (StringUtils.isEmpty(edge.getSecret())) {
            throw new DataValidationException("Edge secret should be specified!");
        }
        if (StringUtils.isEmpty(edge.getRoutingKey())) {
            throw new DataValidationException("Edge routing key should be specified!");
        }
        if (subscriptionService.getLicenseVersion() < 2) {
            if (StringUtils.isEmpty(edge.getEdgeLicenseKey())) {
                throw new DataValidationException("Edge license key should be specified!");
            }
            if (StringUtils.isEmpty(edge.getCloudEndpoint())) {
                throw new DataValidationException("Cloud endpoint should be specified!");
            }
        }
        if (edge.getTenantId() == null) {
            throw new DataValidationException("Edge should be assigned to tenant!");
        } else {
            if (!tenantService.tenantExists(edge.getTenantId())) {
                throw new DataValidationException("Edge is referencing to non-existent tenant!");
            }
        }
        if (edge.getEdgeProfileId() == null) {
            throw new DataValidationException("Edge should be assigned to an edge profile!");
        }
        EdgeProfile profile = edgeProfileDao.findById(edge.getTenantId(), edge.getEdgeProfileId().getId());
        if (profile == null || !profile.getTenantId().equals(edge.getTenantId())) {
            throw new DataValidationException("Edge is referencing to non-existent edge profile!");
        }
        if (edge.getCustomerId() == null) {
            edge.setCustomerId(new CustomerId(NULL_UUID));
        } else if (!edge.getCustomerId().getId().equals(NULL_UUID)) {
            Customer customer = customerDao.findById(edge.getTenantId(), edge.getCustomerId().getId());
            if (customer == null) {
                throw new DataValidationException("Can't assign edge to non-existent customer!");
            }
            if (!customer.getTenantId().getId().equals(edge.getTenantId().getId())) {
                throw new DataValidationException("Can't assign edge to customer from different tenant!");
            }
        }
    }

}
