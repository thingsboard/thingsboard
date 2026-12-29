// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.security.permission;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.alarm.Alarm;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.RuleNodeId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.dao.entity.EntityDaoService;
import org.thingsboard.server.dao.entity.EntityServiceRegistry;
import org.thingsboard.server.service.security.model.SecurityUser;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The originator check of the alarm permission checkers fails closed instead of throwing, so reading or acting on an
 * alarm by id answers 403 and not 500, as the alarm queries leave such alarms out.
 */
class AlarmPermissionCheckerTest {

    private static final TenantId TENANT_ID = TenantId.fromUUID(UUID.randomUUID());

    private Permissions permissions;
    private EntityServiceRegistry registry;
    private SecurityUser user;
    private AlarmPermissionChecker checker;

    @BeforeEach
    void setUp() {
        permissions = mock(Permissions.class);
        registry = mock(EntityServiceRegistry.class);
        user = new SecurityUser();
        user.setTenantId(TENANT_ID);
        checker = new AlarmPermissionChecker() {
            @Override
            protected Permissions permissions() {
                return permissions;
            }

            @Override
            protected EntityServiceRegistry entityServiceRegistry() {
                return registry;
            }
        };
    }

    @Test
    void noOriginatorIsNotReadable() throws Exception {
        assertThat(checker.hasOriginatorPermission(user, Operation.READ, alarm(null))).isFalse();
    }

    @Test
    void originatorTypeWithoutResourceIsNotReadable() throws Exception {
        RuleNodeId originator = new RuleNodeId(UUID.randomUUID());
        assertThat(Resource.resourceFromEntityType(EntityType.RULE_NODE)).isNull();
        givenOriginator(originator, Optional.of(new Device(new DeviceId(UUID.randomUUID()))));

        assertThat(checker.hasOriginatorPermission(user, Operation.READ, alarm(originator))).isFalse();
    }

    @Test
    void originatorResourceWithoutCheckerIsNotReadable() throws Exception {
        DeviceId originator = new DeviceId(UUID.randomUUID());
        givenOriginator(originator, Optional.of(new Device(originator)));
        when(permissions.getPermissionChecker(Resource.DEVICE)).thenReturn(Optional.empty());

        assertThat(checker.hasOriginatorPermission(user, Operation.READ, alarm(originator))).isFalse();
    }

    @Test
    void originatorTypeWithoutEntityServiceIsNotReadable() throws Exception {
        when(permissions.getPermissionChecker(Resource.DEVICE)).thenReturn(Optional.of(PermissionChecker.allowAllPermissionChecker));
        when(registry.getServiceByEntityType(EntityType.DEVICE)).thenThrow(new IllegalArgumentException("Unsupported entity type DEVICE"));

        assertThat(checker.hasOriginatorPermission(user, Operation.READ, alarm(new DeviceId(UUID.randomUUID())))).isFalse();
    }

    @Test
    void missingOriginatorIsNotReadable() throws Exception {
        DeviceId originator = new DeviceId(UUID.randomUUID());
        givenOriginator(originator, Optional.empty());

        assertThat(checker.hasOriginatorPermission(user, Operation.READ, alarm(originator))).isFalse();
    }

    @Test
    void originatorIsCheckedWithItsResourceChecker() throws Exception {
        DeviceId originator = new DeviceId(UUID.randomUUID());
        Device device = new Device(originator);
        device.setTenantId(TENANT_ID);
        givenOriginator(originator, Optional.of(device));

        when(permissions.getPermissionChecker(Resource.DEVICE)).thenReturn(Optional.of(PermissionChecker.allowAllPermissionChecker));
        assertThat(checker.hasOriginatorPermission(user, Operation.READ, alarm(originator))).isTrue();

        when(permissions.getPermissionChecker(Resource.DEVICE)).thenReturn(Optional.of(PermissionChecker.denyAllPermissionChecker));
        assertThat(checker.hasOriginatorPermission(user, Operation.READ, alarm(originator))).isFalse();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void givenOriginator(EntityId originator, Optional entity) {
        EntityDaoService service = mock(EntityDaoService.class);
        when(registry.getServiceByEntityType(originator.getEntityType())).thenReturn(service);
        when(service.findEntity(eq(TENANT_ID), any())).thenReturn(entity);
        when(permissions.getPermissionChecker(Resource.DEVICE)).thenReturn(Optional.of(PermissionChecker.allowAllPermissionChecker));
    }

    private static Alarm alarm(EntityId originator) {
        Alarm alarm = new Alarm();
        alarm.setTenantId(TENANT_ID);
        alarm.setOriginator(originator);
        return alarm;
    }

}
