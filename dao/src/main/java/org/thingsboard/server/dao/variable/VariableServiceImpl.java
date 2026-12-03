// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.variable;

import com.google.common.util.concurrent.FluentFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionalEventListener;
import org.thingsboard.server.cache.variable.VariableCacheEvictEvent;
import org.thingsboard.server.cache.variable.VariableCacheKey;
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
import org.thingsboard.server.dao.service.validator.VariableDataValidator;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static org.thingsboard.server.dao.service.Validator.validateId;
import static org.thingsboard.server.dao.service.Validator.validatePageLink;

@Slf4j
@Service
@RequiredArgsConstructor
public class VariableServiceImpl extends AbstractCachedEntityService<VariableCacheKey, Variable, VariableCacheEvictEvent> implements VariableService {

    public static final String INCORRECT_TENANT_ID = "Incorrect tenantId ";
    public static final String INCORRECT_VARIABLE_ID = "Incorrect variableId ";

    private final VariableDao variableDao;
    private final VariableDataValidator variableValidator;

    @TransactionalEventListener(classes = VariableCacheEvictEvent.class)
    @Override
    public void handleEvictEvent(VariableCacheEvictEvent event) {
        cache.evict(event.names().stream().map(name -> new VariableCacheKey(event.tenantId(), name)).toList());
    }

    @Override
    public Variable saveVariable(TenantId tenantId, Variable variable) {
        log.trace("Executing saveVariable [{}]", variable);
        variableValidator.validate(variable, Variable::getTenantId);
        try {
            Variable savedVariable = variableDao.save(tenantId, variable);
            publishEvictEvent(new VariableCacheEvictEvent(savedVariable.getTenantId(), List.of(savedVariable.getName())));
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
        publishEvictEvent(new VariableCacheEvictEvent(tenantId, List.of(variable.getName())));
        eventPublisher.publishEvent(DeleteEntityEvent.builder().tenantId(tenantId).entityId(variableId).entity(variable).build());
    }

    @Override
    public void deleteEntity(TenantId tenantId, EntityId id, boolean force) {
        deleteVariable(tenantId, new VariableId(id.getId()));
    }

    @Override
    public void deleteByTenantId(TenantId tenantId) {
        log.trace("Executing deleteVariablesByTenantId, tenantId [{}]", tenantId);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        List<String> names = variableDao.findNamesByTenantId(tenantId);
        variableDao.deleteByTenantId(tenantId);
        if (!names.isEmpty()) {
            publishEvictEvent(new VariableCacheEvictEvent(tenantId, names));
        }
    }

    @Override
    public Variable findVariableById(TenantId tenantId, VariableId variableId) {
        log.trace("Executing findVariableById [{}] [{}]", tenantId, variableId);
        validateId(variableId, id -> INCORRECT_VARIABLE_ID + id);
        return variableDao.findById(tenantId, variableId.getId());
    }

    @Override
    public PageData<Variable> findVariablesByTenantId(TenantId tenantId, PageLink pageLink) {
        log.trace("Executing findVariablesByTenantId [{}]", tenantId);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        validatePageLink(pageLink);
        return variableDao.findByTenantId(tenantId, pageLink);
    }

    @Override
    public Map<String, String> findValuesByNames(TenantId tenantId, Collection<String> names) {
        log.trace("Executing findValuesByNames [{}] [{}]", tenantId, names);
        validateId(tenantId, id -> INCORRECT_TENANT_ID + id);
        Map<String, String> values = new HashMap<>();
        for (String name : new LinkedHashSet<>(names)) {
            // One transactional lookup per name: only names that are not cached yet hit the database, and a name that
            // doesn't exist is cached as missing. Unlike a single multi-key load, this stays safe on a Redis cluster.
            Variable variable = cache.getAndPutInTransaction(new VariableCacheKey(tenantId, name),
                    () -> variableDao.findByTenantIdAndName(tenantId, name), true);
            if (variable != null) {
                values.put(name, variable.getValue());
            }
        }
        return values;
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
