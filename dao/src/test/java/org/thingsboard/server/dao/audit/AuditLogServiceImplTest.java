// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.dao.audit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.alarm.Alarm;
import org.thingsboard.server.common.data.alarm.AlarmComment;
import org.thingsboard.server.common.data.alarm.AlarmInfo;
import org.thingsboard.server.common.data.audit.ActionType;
import org.thingsboard.server.common.data.audit.AuditLog;
import org.thingsboard.server.common.data.group.EntityGroup;
import org.thingsboard.server.common.data.id.AlarmId;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.dao.audit.sink.AuditLogSink;
import org.thingsboard.server.dao.entity.EntityService;
import org.thingsboard.server.dao.service.validator.AuditLogDataValidator;
import org.thingsboard.server.dao.sql.JpaExecutorService;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

@ExtendWith(MockitoExtension.class)
public class AuditLogServiceImplTest {

    private final TenantId TENANT_ID = TenantId.fromUUID(UUID.fromString("9114e9ac-6c28-4019-a2a7-b948cb9500d5"));
    private final CustomerId CUSTOMER_ID = new CustomerId(UUID.fromString("d15822ef-09eb-49a6-9068-21b9c8ae3356"));
    private final UserId USER_ID = new UserId(UUID.fromString("47a2c904-3a47-4530-91bb-51068a4610a7"));
    private final DeviceId DEVICE_ID = new DeviceId(UUID.fromString("b913c12a-9942-4cbd-9481-c42dad4831b0"));
    private final EntityGroupId ENTITY_GROUP_ID = new EntityGroupId(UUID.fromString("3d0f6a52-6b4e-4c1f-9d55-0a4c8f6e2b17"));

    private final String USER_NAME = "Test User";

    @InjectMocks
    private AuditLogServiceImpl auditLogService;
    @Mock
    private EntityService entityService;
    @Mock
    private AuditLogLevelFilter auditLogLevelFilter;
    @Mock
    private AuditLogDataValidator auditLogDataValidator;
    @Mock
    private JpaExecutorService executor;
    @Mock
    private AuditLogDao auditLogDao;
    @Mock
    private AuditLogSink auditLogSink;

    @Test
    public void givenEntityIsNull_whenLogEntityAction_thenShouldFetchEntityName() throws Exception {
        // GIVEN
        given(auditLogLevelFilter.logEnabled(any(), any())).willReturn(true);
        given(entityService.fetchEntityName(any(), any())).willReturn(Optional.of("Test device"));

        // WHEN
        auditLogService.logEntityAction(TENANT_ID, CUSTOMER_ID, USER_ID, USER_NAME, DEVICE_ID, null, ActionType.ADDED, null);

        // THEN
        then(entityService).should().fetchEntityName(TENANT_ID, DEVICE_ID);
        verifyEntityName("Test device");
    }

    @Test
    public void givenActionTypeIsAlarmActionAndEntityIsAlarm_whenLogEntityAction_thenShouldGetEntityName() throws Exception {
        // GIVEN
        given(auditLogLevelFilter.logEnabled(any(), any())).willReturn(true);
        Alarm alarm = new Alarm(new AlarmId(UUID.fromString("55f577b3-6ef5-4b99-92dc-70eb78b2a970")));
        alarm.setType("Test alarm");
        AlarmComment comment = new AlarmComment();
        comment.setComment(JacksonUtil.toJsonNode("{\"comment\": \"test\"}"));

        // WHEN
        auditLogService.logEntityAction(TENANT_ID, CUSTOMER_ID, USER_ID, USER_NAME, alarm.getId(), alarm, ActionType.ADDED_COMMENT, null, comment);

        // THEN
        verifyEntityName("Test alarm");
    }

    @Test
    public void givenActionTypeIsAlarmActionAndEntityIsAlarmInfo_whenLogEntityAction_thenShouldGetEntityOriginatorName() throws Exception {
        // GIVEN
        given(auditLogLevelFilter.logEnabled(any(), any())).willReturn(true);
        AlarmInfo alarmInfo = new AlarmInfo();
        alarmInfo.setOriginatorName("Test device");

        // WHEN
        auditLogService.logEntityAction(TENANT_ID, CUSTOMER_ID, USER_ID, USER_NAME, DEVICE_ID, alarmInfo, ActionType.ALARM_ASSIGNED, null);

        // THEN
        verifyEntityName("Test device");
    }

    @Test
    public void givenActionTypeIsAlarmActionAndEntityIsAlarm_whenLogEntityAction_thenShouldFetchEntityName() throws Exception {
        // GIVEN
        given(auditLogLevelFilter.logEnabled(any(), any())).willReturn(true);
        given(entityService.fetchEntityName(any(), any())).willReturn(Optional.of("Test alarm"));

        // WHEN
        auditLogService.logEntityAction(TENANT_ID, CUSTOMER_ID, USER_ID, USER_NAME, DEVICE_ID, new Alarm(), ActionType.ALARM_DELETE, null);

        // THEN
        then(entityService).should().fetchEntityName(TENANT_ID, DEVICE_ID);
        verifyEntityName("Test alarm");
    }

    @ParameterizedTest
    @EnumSource(value = ActionType.class, names = {"MADE_PUBLIC", "MADE_PRIVATE"})
    public void givenMadePublicOrPrivate_whenLogEntityAction_thenActionDataHasOnlyEntityGroupFields(ActionType actionType) throws Exception {
        // GIVEN
        given(auditLogLevelFilter.logEnabled(any(), any())).willReturn(true);
        EntityGroup entityGroup = new EntityGroup(ENTITY_GROUP_ID);
        entityGroup.setName("Test group");

        // WHEN
        auditLogService.logEntityAction(TENANT_ID, CUSTOMER_ID, USER_ID, USER_NAME, ENTITY_GROUP_ID, entityGroup, actionType, null,
                ENTITY_GROUP_ID.toString(), "Test group");

        // THEN
        assertThat(captureSavedAuditLog().getActionData()).isEqualTo(JacksonUtil.newObjectNode()
                .put("entityGroupId", ENTITY_GROUP_ID.toString())
                .put("entityGroupName", "Test group"));
    }

    @Test
    public void givenRemovedFromEntityGroup_whenLogEntityAction_thenActionDataHasNoRelation() throws Exception {
        // GIVEN
        given(auditLogLevelFilter.logEnabled(any(), any())).willReturn(true);
        Device device = new Device(DEVICE_ID);
        device.setName("Test device");

        // WHEN
        auditLogService.logEntityAction(TENANT_ID, CUSTOMER_ID, USER_ID, USER_NAME, DEVICE_ID, device, ActionType.REMOVED_FROM_ENTITY_GROUP, null,
                DEVICE_ID.toString(), ENTITY_GROUP_ID.toString(), "Test group");

        // THEN
        assertThat(captureSavedAuditLog().getActionData()).isEqualTo(JacksonUtil.newObjectNode()
                .put("entityId", DEVICE_ID.toString())
                .put("removedFromEntityGroupId", ENTITY_GROUP_ID.toString())
                .put("removedFromEntityGroupName", "Test group"));
    }

    private AuditLog captureSavedAuditLog() throws Exception {
        ArgumentCaptor<Callable> submitTask = ArgumentCaptor.forClass(Callable.class);
        then(executor).should().submit(submitTask.capture());
        submitTask.getValue().call();
        ArgumentCaptor<AuditLog> auditLogEntry = ArgumentCaptor.forClass(AuditLog.class);
        then(auditLogDao).should().save(eq(TENANT_ID), auditLogEntry.capture());
        return auditLogEntry.getValue();
    }

    private void verifyEntityName(String entityName) throws Exception {
        then(auditLogDataValidator).should().validate(any(AuditLog.class), any());
        assertThat(captureSavedAuditLog().getEntityName()).isEqualTo(entityName);
        then(auditLogSink).should().logAction(any());
    }

}
