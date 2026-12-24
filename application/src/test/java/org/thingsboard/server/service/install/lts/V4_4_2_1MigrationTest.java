// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.install.lts;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.id.RoleId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.permission.Operation;
import org.thingsboard.server.common.data.permission.Resource;
import org.thingsboard.server.common.data.role.Role;
import org.thingsboard.server.common.data.role.RoleType;
import org.thingsboard.server.dao.role.RoleService;
import org.thingsboard.server.service.security.permission.UserPermissionsService;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class V4_4_2_1MigrationTest {

    private static final TenantId TENANT_ID = TenantId.fromUUID(UUID.randomUUID());

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private RoleService roleService;
    @Mock
    private UserPermissionsService userPermissionsService;

    private V4_4_2_1Migration migration;

    @BeforeEach
    void setUp() {
        migration = new V4_4_2_1Migration(jdbcTemplate, roleService, provider(userPermissionsService), 1000);
    }

    @Test
    void savesTheRoleAndEvictsItsUsersCachedPermissions() throws Exception {
        Role role = givenRoles(role("Excludes device write", "{\"DEVICE\":[\"WRITE\"]}")).get(0);
        Role saved = role("saved", "{}");
        when(roleService.saveRole(eq(TENANT_ID), any(Role.class))).thenReturn(saved);

        migration.applyAfterCommit();

        verify(roleService).saveRole(eq(TENANT_ID), argThat(r -> r.getId().equals(role.getId())
                && r.getExcludedPermissions().equals(JacksonUtil.toJsonNode("{\"DEVICE\":[\"WRITE\",\"RULE_ENGINE_CALL\"]}"))));
        verify(userPermissionsService).onRoleUpdated(saved);
    }

    @Test
    void retriesARoleOnceAfterAFailedSave() throws Exception {
        givenRoles(role("Edited concurrently", "{\"ASSET\":[\"WRITE\"]}"));
        Role saved = role("saved", "{}");
        when(roleService.saveRole(eq(TENANT_ID), any(Role.class)))
                .thenThrow(new ConcurrencyFailureException("version conflict"))
                .thenReturn(saved);

        migration.applyAfterCommit();

        verify(roleService, times(2)).saveRole(eq(TENANT_ID), any(Role.class));
        verify(userPermissionsService).onRoleUpdated(saved);
    }

    @Test
    void skipsARoleThatKeepsFailingAndUpdatesTheOthers() throws Exception {
        List<Role> roles = givenRoles(role("Broken role", "{\"DEVICE\":[\"WRITE\"]}"), role("Good role", "{\"ASSET\":[\"WRITE\"]}"));
        Role broken = roles.get(0);
        Role good = roles.get(1);
        Role savedGood = role("saved good", "{}");
        when(roleService.saveRole(eq(TENANT_ID), argThat(r -> r != null && r.getId().equals(broken.getId()))))
                .thenThrow(new IllegalArgumentException("invalid role"));
        when(roleService.saveRole(eq(TENANT_ID), argThat(r -> r != null && r.getId().equals(good.getId())))).thenReturn(savedGood);

        // not fatal: the upgrade goes on
        migration.applyAfterCommit();

        verify(roleService, times(2)).saveRole(eq(TENANT_ID), argThat(r -> r != null && r.getId().equals(broken.getId())));
        verify(userPermissionsService).onRoleUpdated(savedGood);
        verify(userPermissionsService, never()).onRoleUpdated(argThat(r -> r != null && r.getId().equals(broken.getId())));
        // the role instance handed out by the service (possibly its cached copy) is not modified by a failed attempt
        assertThat(broken.getExcludedPermissions()).isEqualTo(JacksonUtil.toJsonNode("{\"DEVICE\":[\"WRITE\"]}"));
    }

    @Test
    void roleThatNoLongerNeedsTheChangeIsNotSaved() throws Exception {
        givenRoles(role("Already migrated", "{\"DEVICE\":[\"WRITE\",\"RULE_ENGINE_CALL\"]}"));

        migration.applyAfterCommit();

        // decided on the batch row alone: the role is not even loaded
        verify(roleService, never()).findRoleById(any(), any());
        verify(roleService, never()).saveRole(any(), any());
        verify(userPermissionsService, never()).onRoleUpdated(any());
    }

    @Test
    void savesRolesWithoutUserPermissionsServiceInInstallMode() throws Exception {
        V4_4_2_1Migration installMode = new V4_4_2_1Migration(jdbcTemplate, roleService, provider(null), 1000);
        givenRoles(role("Install mode", "{\"DEVICE\":[\"WRITE\"]}"));
        when(roleService.saveRole(eq(TENANT_ID), any(Role.class))).thenReturn(role("saved", "{}"));

        installMode.applyAfterCommit();

        verify(roleService).saveRole(eq(TENANT_ID), any(Role.class));
        verify(userPermissionsService, never()).onRoleUpdated(any());
    }

    private static ObjectProvider<UserPermissionsService> provider(UserPermissionsService service) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        if (service != null) {
            beanFactory.addBean("userPermissionsService", service);
        }
        return beanFactory.getBeanProvider(UserPermissionsService.class);
    }

    private List<Role> givenRoles(Role... roles) {
        List<V4_4_2_1Migration.RoleRef> refs = new ArrayList<>();
        for (Role role : roles) {
            refs.add(new V4_4_2_1Migration.RoleRef(TENANT_ID, role.getId(), role.getName(), role.getExcludedPermissions().toString()));
            lenient().when(roleService.findRoleById(TENANT_ID, role.getId())).thenReturn(role);
        }
        doReturn(refs).when(jdbcTemplate).query(eq(V4_4_2_1Migration.ROLES_EXCLUDING_WRITE_OR_READ_SQL), any(RowMapper.class),
                any(), eq(RoleType.GENERIC.name()), eq("%\"WRITE\"%"), eq("%\"READ\"%"), any());
        return List.of(roles);
    }

    private static Role role(String name, String excludedPermissions) {
        Role role = new Role(new RoleId(UUID.randomUUID()));
        role.setTenantId(TENANT_ID);
        role.setName(name);
        role.setType(RoleType.GENERIC);
        role.setPermissions(JacksonUtil.toJsonNode("{\"ALL\":[\"ALL\"]}"));
        role.setExcludedPermissions(JacksonUtil.toJsonNode(excludedPermissions));
        return role;
    }

    @Test
    void originatorResourcesArePinnedToThoseOf4421() {
        assertThat(V4_4_2_1Migration.RULE_ENGINE_ORIGINATOR_RESOURCES).containsExactlyInAnyOrder(Resource.ALL,
                Resource.DEVICE, Resource.ASSET, Resource.ENTITY_VIEW, Resource.CUSTOMER, Resource.EDGE,
                Resource.TENANT, Resource.USER, Resource.DEVICE_PROFILE, Resource.ASSET_PROFILE, Resource.AGENT);
    }

    // One direction only: a later release may give RULE_ENGINE_CALL to more resources without breaking this test.
    // If it does, roles that exclude WRITE on those resources gain the operation too, and need a migration of their own.
    @Test
    void everyPinnedResourceAllowsRuleEngineCall() {
        for (Resource resource : V4_4_2_1Migration.RULE_ENGINE_ORIGINATOR_RESOURCES) {
            assertThat(Resource.operationsByResource.get(resource)).as("operations of %s", resource).contains(Operation.RULE_ENGINE_CALL);
        }
    }

    @Test
    void excludedWriteOnOriginatorResourcesAlsoExcludesRuleEngineCall() {
        JsonNode excluded = JacksonUtil.toJsonNode("""
                {"DEVICE":["WRITE"],"ALL":["WRITE","DELETE"],"DASHBOARD":["WRITE"],"ASSET":["WRITE_ATTRIBUTES"]}""");

        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isTrue();

        assertThat(excluded).isEqualTo(JacksonUtil.toJsonNode("""
                {"DEVICE":["WRITE","RULE_ENGINE_CALL"],"ALL":["WRITE","DELETE","RULE_ENGINE_CALL"],
                 "DASHBOARD":["WRITE"],"ASSET":["WRITE_ATTRIBUTES"]}"""));
    }

    @Test
    void isIdempotent() {
        JsonNode excluded = JacksonUtil.toJsonNode("{\"ASSET\":[\"WRITE\"]}");

        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isTrue();
        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isFalse();
        assertThat(excluded).isEqualTo(JacksonUtil.toJsonNode("{\"ASSET\":[\"WRITE\",\"RULE_ENGINE_CALL\"]}"));
    }

    @Test
    void listThatExcludesAllOperationsIsLeftAsIs() {
        JsonNode excluded = JacksonUtil.toJsonNode("{\"DEVICE\":[\"ALL\",\"WRITE\"]}");

        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(excluded)).isFalse();
    }

    @Test
    void noExcludedPermissionsMeansNothingToDo() {
        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(null)).isFalse();
        assertThat(V4_4_2_1Migration.excludeRuleEngineCallWhereWriteIsExcluded(JacksonUtil.newObjectNode())).isFalse();
        assertThat(V4_4_2_1Migration.excludeNewOperations(null)).isFalse();
        assertThat(V4_4_2_1Migration.excludeNewOperations(JacksonUtil.newObjectNode())).isFalse();
    }

    @Test
    void savesARoleThatExcludesAlarmRead() throws Exception {
        Role role = givenRoles(role("Excludes alarm read", "{\"ALARM\":[\"READ\"]}")).get(0);
        Role saved = role("saved", "{}");
        when(roleService.saveRole(eq(TENANT_ID), any(Role.class))).thenReturn(saved);

        migration.applyAfterCommit();

        verify(roleService).saveRole(eq(TENANT_ID), argThat(r -> r.getId().equals(role.getId())
                && r.getExcludedPermissions().equals(JacksonUtil.toJsonNode("{\"ALARM\":[\"READ\",\"READ_BY_ORIGINATOR\"]}"))));
        verify(userPermissionsService).onRoleUpdated(saved);
    }

    @Test
    void alarmReadResourcesArePinnedToThoseOf4421() {
        assertThat(V4_4_2_1Migration.ALARM_READ_RESOURCES).containsExactlyInAnyOrder(Resource.ALL, Resource.ALARM);
        assertThat(Resource.operationsByResource.get(Resource.ALARM)).contains(Operation.READ_BY_ORIGINATOR);
    }

    @Test
    void excludedReadOnAlarmsAlsoExcludesReadByOriginator() {
        JsonNode excluded = JacksonUtil.toJsonNode("""
                {"ALARM":["READ"],"ALL":["READ","DELETE"],"DEVICE":["READ"],"ASSET":["READ_ATTRIBUTES"]}""");

        assertThat(V4_4_2_1Migration.excludeReadByOriginatorWhereReadIsExcluded(excluded)).isTrue();

        assertThat(excluded).isEqualTo(JacksonUtil.toJsonNode("""
                {"ALARM":["READ","READ_BY_ORIGINATOR"],"ALL":["READ","DELETE","READ_BY_ORIGINATOR"],
                 "DEVICE":["READ"],"ASSET":["READ_ATTRIBUTES"]}"""));
    }

    @Test
    void excludesBothNewOperationsInOnePass() {
        JsonNode excluded = JacksonUtil.toJsonNode("{\"ALL\":[\"READ\",\"WRITE\"]}");

        assertThat(V4_4_2_1Migration.excludeNewOperations(excluded)).isTrue();
        assertThat(V4_4_2_1Migration.excludeNewOperations(excluded)).isFalse();

        assertThat(excluded).isEqualTo(JacksonUtil.toJsonNode("{\"ALL\":[\"READ\",\"WRITE\",\"RULE_ENGINE_CALL\",\"READ_BY_ORIGINATOR\"]}"));
    }

    @Test
    void alarmListThatExcludesAllOperationsIsLeftAsIs() {
        JsonNode excluded = JacksonUtil.toJsonNode("{\"ALARM\":[\"ALL\"]}");

        assertThat(V4_4_2_1Migration.excludeReadByOriginatorWhereReadIsExcluded(excluded)).isFalse();
    }
}
