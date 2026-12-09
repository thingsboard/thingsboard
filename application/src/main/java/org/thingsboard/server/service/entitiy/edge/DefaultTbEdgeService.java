// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.entitiy.edge;

import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.edge.Edge;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.EdgeId;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.dao.relation.RelationService;
import org.thingsboard.server.dao.rule.RuleChainService;
import org.thingsboard.server.queue.util.TbCoreComponent;
import org.thingsboard.server.service.edge.profile.EdgeProfileApplier;
import org.thingsboard.server.service.entitiy.AbstractTbEntityService;

import java.util.Collections;
import java.util.List;

@AllArgsConstructor
@TbCoreComponent
@Service
@Slf4j
public class DefaultTbEdgeService extends AbstractTbEntityService implements TbEdgeService {

    private final EdgeProfileApplier edgeProfileApplier;
    private final RuleChainService ruleChainService;
    private final RelationService relationService;

    @Override
    public Edge save(Edge edge, EntityGroup entityGroup, User user) throws Exception {
        return save(edge, entityGroup != null ? Collections.singletonList(entityGroup) : Collections.emptyList(), user);
    }

    @Override
    public Edge save(Edge edge, List<EntityGroup> entityGroups, User user) throws Exception {
        if (entityGroups == null) {
            entityGroups = Collections.emptyList();
        }
        ActionType actionType = edge.getId() == null ? ActionType.ADDED : ActionType.UPDATED;
        TenantId tenantId = edge.getTenantId();
        try {
            String oldEdgeName = null;
            Edge edgeById = null;
            if (ActionType.UPDATED.equals(actionType)) {
                edgeById = edgeService.findEdgeById(tenantId, edge.getId());
                if (edgeById != null) {
                    oldEdgeName = edgeById.getName();
                }
            }
            Edge savedEdge = checkNotNull(edgeProfileApplier.saveAndApply(edge));
            EdgeId edgeId = savedEdge.getId();

            if (!entityGroups.isEmpty() && ActionType.ADDED.equals(actionType)) {
                for (EntityGroup entityGroup : entityGroups) {
                    entityGroupService.addEntityToEntityGroup(tenantId, entityGroup.getId(), edgeId);
                }
            }

            if (ActionType.ADDED.equals(actionType)) {
                edgeService.assignTenantAdministratorsAndUsersGroupToEdge(tenantId, savedEdge.getId());
                if (EntityType.CUSTOMER.equals(edge.getOwnerId().getEntityType())) {
                    Customer customerById = customerService.findCustomerById(tenantId, new CustomerId(edge.getOwnerId().getId()));
                    edgeService.assignCustomerAdministratorsAndUsersGroupToEdge(tenantId, savedEdge.getId(), customerById.getId(), customerById.getParentCustomerId());
                }
            }

            if (oldEdgeName != null && !oldEdgeName.equals(savedEdge.getName())) {
                String customerName = null;
                if (EntityType.CUSTOMER.equals(edge.getOwnerId().getEntityType())) {
                    Customer customer = customerService.findCustomerById(tenantId, new CustomerId(edge.getOwnerId().getId()));
                    customerName = customer.getName();
                }
                edgeService.renameEdgeAllGroups(tenantId, savedEdge, oldEdgeName, customerName, customerName);
            }

            logEntityActionService.logEntityAction(tenantId, edgeId, savedEdge, savedEdge.getCustomerId(), actionType, user);

            return savedEdge;
        } catch (Exception e) {
            logEntityActionService.logEntityAction(tenantId, emptyId(EntityType.EDGE), edge, actionType, user, e);
            throw e;
        }
    }

    @Override
    public void delete(EdgeId edgeId, User user) {
        Edge edge = edgeService.findEdgeById(user.getTenantId(), edgeId);
        this.delete(edge, user);
    }

    @Override
    public void delete(Edge edge, User user) {
        ActionType actionType = ActionType.DELETED;
        EdgeId edgeId = edge.getId();
        TenantId tenantId = edge.getTenantId();
        try {
            edgeService.deleteEdge(tenantId, edgeId);
            logEntityActionService.logEntityAction(tenantId, edgeId, edge, edge.getCustomerId(), actionType, user, edgeId.toString());
        } catch (Exception e) {
            logEntityActionService.logEntityAction(tenantId, emptyId(EntityType.EDGE), actionType,
                    user, e, edgeId.toString());
            throw e;
        }
    }

    @Override
    public Edge setEdgeRootRuleChain(Edge edge, RuleChainId ruleChainId, User user) throws Exception {
        TenantId tenantId = edge.getTenantId();
        EdgeId edgeId = edge.getId();
        try {
            // a root without its relation never reaches the edge; assigning first also rejects a non-edge rule chain
            if (!relationService.checkRelation(tenantId, edgeId, ruleChainId, EntityRelation.CONTAINS_TYPE, RelationTypeGroup.EDGE)) {
                ruleChainService.assignRuleChainToEdge(tenantId, ruleChainId, edgeId);
            }
            Edge updated = edgeService.setEdgeRootRuleChain(tenantId, edge, ruleChainId);
            logEntityActionService.logEntityAction(tenantId, edgeId, updated, updated.getCustomerId(), ActionType.UPDATED, user);
            return updated;
        } catch (Exception e) {
            logEntityActionService.logEntityAction(tenantId, emptyId(EntityType.EDGE), ActionType.UPDATED, user, e, edgeId.toString());
            throw e;
        }
    }

}
