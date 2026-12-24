// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.permission;

import org.thingsboard.server.common.data.TenantEntity;
import org.thingsboard.server.common.data.alarm.Alarm;
import org.thingsboard.server.common.data.exception.ThingsboardException;
import org.thingsboard.server.common.data.id.AlarmId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.HasId;
import org.thingsboard.server.common.data.permission.AlarmReadPermissions;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.dao.entity.EntityServiceRegistry;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.util.Optional;

/**
 * The checks the tenant and customer alarm permission checkers share: READ_BY_ORIGINATOR reads alarms too, and which
 * alarms it reads depends on the alarm's originator.
 */
abstract class AlarmPermissionChecker implements PermissionChecker<AlarmId, Alarm> {

    // READ_BY_ORIGINATOR reads alarms too: which ones the alarm queries and the per-alarm checks narrow down
    @Override
    public boolean hasPermission(SecurityUser user, Resource resource, Operation operation) {
        return operation == Operation.READ ? AlarmReadPermissions.canReadAlarms(user.getUserPermissions())
                : user.getUserPermissions().hasGenericPermission(resource, operation);
    }

    // The checkers of the authority the alarm's originator is checked against
    protected abstract Permissions permissions();

    // Called per check, not at construction: the registry is injected after the checker is created
    protected abstract EntityServiceRegistry entityServiceRegistry();

    /**
     * Whether the user has the operation on the alarm's originator. Fails closed (false, not an exception) for an
     * originator that is missing, of a type without a resource, checker or entity service, or not a tenant entity:
     * the alarm queries leave such alarms out too.
     */
    protected boolean hasOriginatorPermission(SecurityUser user, Operation operation, Alarm alarm) throws ThingsboardException {
        return hasOriginatorPermission(user, operation, alarm, findOriginator(user, alarm));
    }

    /**
     * As {@link #hasOriginatorPermission(SecurityUser, Operation, Alarm)}, with the originator already loaded by
     * {@link #findOriginator}, for a caller that checks more than one operation on it.
     */
    @SuppressWarnings("unchecked")
    protected boolean hasOriginatorPermission(SecurityUser user, Operation operation, Alarm alarm, Optional<TenantEntity> originator) throws ThingsboardException {
        if (originator.isEmpty()) {
            return false;
        }
        EntityId originatorId = alarm.getOriginator();
        Resource resource = Resource.resourceFromEntityType(originatorId.getEntityType());
        Optional<PermissionChecker> checker = resource != null ? permissions().getPermissionChecker(resource) : Optional.empty();
        return checker.isPresent() && checker.get().hasPermission(user, operation, originatorId, originator.get());
    }

    // The alarm's originator, empty when there is none, it no longer exists, its type has no entity service or it is
    // not a tenant entity
    protected Optional<TenantEntity> findOriginator(SecurityUser user, Alarm alarm) {
        EntityId originatorId = alarm.getOriginator();
        if (originatorId == null) {
            return Optional.empty();
        }
        Optional<HasId<?>> originator;
        try {
            originator = entityServiceRegistry().getServiceByEntityType(originatorId.getEntityType()).findEntity(user.getTenantId(), originatorId);
        } catch (IllegalArgumentException e) {
            // No entity service for the originator type
            return Optional.empty();
        }
        return originator.filter(TenantEntity.class::isInstance).map(TenantEntity.class::cast);
    }

}
