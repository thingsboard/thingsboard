// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.dao.sql.variable;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.thingsboard.server.dao.model.sql.VariableEntity;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface VariableRepository extends JpaRepository<VariableEntity, UUID> {

    @Query("SELECT v FROM VariableEntity v WHERE v.tenantId = :tenantId AND " +
            "(:searchText is NULL OR ilike(v.name, concat('%', :searchText, '%')) = true)")
    Page<VariableEntity> findByTenantId(@Param("tenantId") UUID tenantId,
                                        @Param("searchText") String searchText,
                                        Pageable pageable);

    List<VariableEntity> findByTenantIdAndNameIn(UUID tenantId, Collection<String> names);

    @Query("SELECT v.name FROM VariableEntity v WHERE v.tenantId = :tenantId")
    List<String> findNamesByTenantId(@Param("tenantId") UUID tenantId);

    VariableEntity findByTenantIdAndName(UUID tenantId, String name);

    @Transactional
    @Modifying
    @Query("DELETE FROM VariableEntity v WHERE v.tenantId = :tenantId")
    void deleteByTenantId(@Param("tenantId") UUID tenantId);

}
