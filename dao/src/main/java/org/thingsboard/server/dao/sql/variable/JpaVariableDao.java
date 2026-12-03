// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.sql.variable;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.variable.Variable;
import org.thingsboard.server.dao.DaoUtil;
import org.thingsboard.server.dao.model.sql.VariableEntity;
import org.thingsboard.server.dao.sql.JpaAbstractDao;
import org.thingsboard.server.dao.util.SqlDao;
import org.thingsboard.server.dao.variable.VariableDao;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

@Slf4j
@SqlDao
@Component
public class JpaVariableDao extends JpaAbstractDao<VariableEntity, Variable> implements VariableDao {

    @Autowired
    private VariableRepository variableRepository;

    @Override
    public PageData<Variable> findByTenantId(TenantId tenantId, PageLink pageLink) {
        return DaoUtil.toPageData(variableRepository.findByTenantId(tenantId.getId(), pageLink.getTextSearch(), DaoUtil.toPageable(pageLink)));
    }

    @Override
    public List<Variable> findByTenantIdAndNames(TenantId tenantId, Collection<String> names) {
        return DaoUtil.convertDataList(variableRepository.findByTenantIdAndNameIn(tenantId.getId(), names));
    }

    @Override
    public List<String> findNamesByTenantId(TenantId tenantId) {
        return variableRepository.findNamesByTenantId(tenantId.getId());
    }

    @Override
    public Variable findByTenantIdAndName(TenantId tenantId, String name) {
        return DaoUtil.getData(variableRepository.findByTenantIdAndName(tenantId.getId(), name));
    }

    @Override
    public void deleteByTenantId(TenantId tenantId) {
        variableRepository.deleteByTenantId(tenantId.getId());
    }

    @Override
    protected Class<VariableEntity> getEntityClass() {
        return VariableEntity.class;
    }

    @Override
    protected JpaRepository<VariableEntity, UUID> getRepository() {
        return variableRepository;
    }

    @Override
    public EntityType getEntityType() {
        return EntityType.VARIABLE;
    }

}
