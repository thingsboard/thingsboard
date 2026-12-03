// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.variable;

import com.google.common.util.concurrent.FluentFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.thingsboard.server.cache.variable.VariableCacheEvictEvent;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.HasId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.VariableId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.entity.AbstractCachedEntityService;
import org.thingsboard.server.dao.eventsourcing.DeleteEntityEvent;
import org.thingsboard.server.dao.eventsourcing.SaveEntityEvent;
import org.thingsboard.server.dao.service.Validator;
import org.thingsboard.server.dao.service.validator.VariableDataValidator;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static org.thingsboard.server.dao.service.Validator.validateId;

@Slf4j
@Service
@RequiredArgsConstructor
public class VariableServiceImpl extends AbstractCachedEntityService<TenantId, HashMap<String, String>, VariableCacheEvictEvent> implements VariableService {

    public static final String INCORRECT_TENANT_ID = "Incorrect tenantId ";
    public static final String INCORRECT_VARIABLE_ID = "Incorrect variableId ";

    private final VariableDao variableDao;
    private final VariableDataValidator variableValidator;

    @TransactionalEventListener(classes = VariableCacheEvictEvent.class)
    @Override
    public void handleEvictEvent(VariableCacheEvictEvent event) {
        cache.evict(event.tenantId());
    }

    @Override
    public Variable saveVariable(TenantId tenantId, Variable variable) {
        log.trace("Executing saveVariable [{}]", variable);
        variableValidator.validate(variable, Variable::getTenantId);
        try {
            Variable savedVariable = variableDao.save(tenantId, variable);
            publishEvictEvent(new VariableCacheEvictEvent(savedVariable.getTenantId()));
            eventPublisher.publishEvent(SaveEntityEvent.builder().tenantId(tenantId).entityId(savedVariable.getId())
                    .entity(savedVariable).created(variable.getId() == null).build());
            return savedVariable;
        } catch (Exception e) {
            checkConstraintViolation(e, "variable_unq_key", "Variable with such name already exists!");
            throw e;
        }
    }

    @Override
    public void deleteVariable(TenantId tenantId, VariableId variableId) {
        log.trace("Executing deleteVariable [{}]", variableId);
        validateId(variableId, id -> INCORRECT_VARIABLE_ID + id);
        Variable variable = variableDao.findById(tenantId, variableId.getId());
        if (variable == null) {
            return;
        }
        variableDao.removeById(tenantId, variableId.getId());
        publishEvictEvent(new VariableCacheEvictEvent(tenantId));
        eventPublisher.publishEvent(DeleteEntityEvent.builder().tenantId(tenantId).entityId(variableId).entity(variable).build());
    }

    @Override
    public void deleteEntity(TenantId tenantId, EntityId id, boolean force) {
        deleteVariable(tenantId, new VariableId(id.getId()));
    }

    @Override
    public void deleteByTenantId(TenantId tenantId) {
        log.trace("Executing deleteVariablesByTenantId, tenantId [{}]", tenantId);
        Validator.validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        variableDao.deleteByTenantId(tenantId);
        publishEvictEvent(new VariableCacheEvictEvent(tenantId));
    }

    @Override
    public Variable findVariableById(TenantId tenantId, VariableId variableId) {
        log.trace("Executing findVariableById [{}] [{}]", tenantId, variableId);
        validateId(variableId, id -> INCORRECT_VARIABLE_ID + id);
        return variableDao.findById(tenantId, variableId.getId());
    }

    @Override
    public Variable findVariableByTenantIdAndName(TenantId tenantId, String name) {
        log.trace("Executing findVariableByTenantIdAndName [{}] [{}]", tenantId, name);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        return variableDao.findByTenantIdAndName(tenantId, name);
    }

    @Override
    public PageData<Variable> findVariablesByTenantId(TenantId tenantId, PageLink pageLink) {
        log.trace("Executing findVariablesByTenantId [{}]", tenantId);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        Validator.validatePageLink(pageLink);
        return variableDao.findByTenantId(tenantId, pageLink);
    }

    @Override
    public Map<String, String> findValuesByTenantId(TenantId tenantId) {
        log.trace("Executing findValuesByTenantId [{}]", tenantId);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        HashMap<String, String> values = cache.getAndPutInTransaction(tenantId, () -> {
            HashMap<String, String> result = new HashMap<>();
            variableDao.findAllByTenantId(tenantId).forEach(variable -> result.put(variable.getName(), variable.getValue()));
            return result;
        }, true);
        return values != null ? Collections.unmodifiableMap(values) : Collections.emptyMap();
    }

    @Override
    public Optional<HasId<?>> findEntity(TenantId tenantId, EntityId entityId) {
        return Optional.ofNullable(findVariableById(tenantId, new VariableId(entityId.getId())));
    }

    @Override
    public FluentFuture<Optional<HasId<?>>> findEntityAsync(TenantId tenantId, EntityId entityId) {
        return FluentFuture.from(variableDao.findByIdAsync(tenantId, entityId.getId()))
                .transform(Optional::ofNullable, directExecutor());
    }

    @Override
    public EntityType getEntityType() {
        return EntityType.VARIABLE;
    }

}
