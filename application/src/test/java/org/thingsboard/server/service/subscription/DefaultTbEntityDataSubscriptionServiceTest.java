// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.subscription;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.query.AlarmDataQuery;
import org.thingsboard.server.common.data.query.EntityCountQuery;
import org.thingsboard.server.dao.alarm.AlarmService;
import org.thingsboard.server.dao.entity.EntityService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.ws.WebSocketService;
import org.thingsboard.server.service.ws.WebSocketSessionRef;
import org.thingsboard.server.service.ws.WsCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.AlarmCountCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.AlarmDataCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.AlarmStatusCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.EntityCountCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.EntityDataCmd;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class DefaultTbEntityDataSubscriptionServiceTest {

    private static final String SESSION_ID = "session";

    private DefaultTbEntityDataSubscriptionService service;
    private WebSocketService wsService;
    private EntityService entityService;
    private AlarmService alarmService;
    private ScheduledExecutorService scheduler;
    private WebSocketSessionRef sessionRef;

    @BeforeEach
    void setUp() {
        service = new DefaultTbEntityDataSubscriptionService();
        wsService = mock();
        entityService = mock();
        alarmService = mock();
        scheduler = mock();
        willReturn(mock(ScheduledFuture.class)).given(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any(TimeUnit.class));
        ReflectionTestUtils.setField(service, "wsService", wsService);
        ReflectionTestUtils.setField(service, "entityService", entityService);
        ReflectionTestUtils.setField(service, "alarmService", alarmService);
        ReflectionTestUtils.setField(service, "localSubscriptionService", mock(TbLocalSubscriptionService.class));
        ReflectionTestUtils.setField(service, "scheduler", scheduler);
        ReflectionTestUtils.setField(service, "dynamicPageLinkRefreshInterval", 6L);

        SecurityUser securityUser = mock();
        willReturn(TenantId.fromUUID(UUID.randomUUID())).given(securityUser).getTenantId();
        sessionRef = mock();
        willReturn(SESSION_ID).given(sessionRef).getSessionId();
        willReturn(securityUser).given(sessionRef).getSecurityCtx();
    }

    @AfterEach
    void tearDown() {
        service.cancelAllSessionSubscriptions(SESSION_ID);
    }

    @Test
    void entityCountCmdForOpenSessionKeepsContextAndRefreshTask() {
        willReturn(true).given(wsService).hasSession(SESSION_ID);

        service.handleCmd(sessionRef, new EntityCountCmd(1, new EntityCountQuery()));

        assertThat(getSubscriptionsBySessionId()).containsOnlyKeys(SESSION_ID);
        verify(scheduler).scheduleWithFixedDelay(any(), anyLong(), anyLong(), any(TimeUnit.class));
    }

    @ParameterizedTest
    @MethodSource("commandsForClosedSession")
    void commandForClosedSessionLeavesNothingBehind(WsCmd cmd, boolean checkedOnEntry) {
        if (checkedOnEntry) {
            willReturn(true, false).given(wsService).hasSession(SESSION_ID);
        } else {
            willReturn(false).given(wsService).hasSession(SESSION_ID);
        }

        handle(cmd);

        assertThat(getSubscriptionsBySessionId()).isEmpty();
        verifyNoInteractions(entityService, alarmService, scheduler);
    }

    static Stream<Arguments> commandsForClosedSession() {
        return Stream.of(
                Arguments.of(new EntityDataCmd(1, null, null, null, null), true),
                Arguments.of(new AlarmDataCmd(1, new AlarmDataQuery()), true),
                Arguments.of(new EntityCountCmd(1, new EntityCountQuery()), false),
                Arguments.of(new AlarmCountCmd(1, null), false),
                Arguments.of(new AlarmStatusCmd(1, new DeviceId(UUID.randomUUID()), null, null), false)
        );
    }

    @Test
    void contextCreatedAfterSessionCleanupIsStopped() {
        willReturn(true).given(wsService).hasSession(SESSION_ID);
        service.handleCmd(sessionRef, new EntityCountCmd(1, new EntityCountQuery()));
        AtomicReference<Map<Integer, TbAbstractSubCtx>> detached = new AtomicReference<>();
        willAnswer(invocation -> {
            detached.set(getSubscriptionsBySessionId().remove(SESSION_ID));
            return false;
        }).given(wsService).hasSession(SESSION_ID);

        service.handleCmd(sessionRef, new EntityCountCmd(2, new EntityCountQuery()));

        assertThat(detached.get()).containsKey(2);
        assertThat(detached.get().get(2).isStopped()).isTrue();
        assertThat(getSubscriptionsBySessionId()).isEmpty();
    }

    private void handle(WsCmd cmd) {
        switch (cmd) {
            case EntityDataCmd c -> service.handleCmd(sessionRef, c);
            case AlarmDataCmd c -> service.handleCmd(sessionRef, c);
            case EntityCountCmd c -> service.handleCmd(sessionRef, c);
            case AlarmCountCmd c -> service.handleCmd(sessionRef, c);
            case AlarmStatusCmd c -> service.handleCmd(sessionRef, c);
            default -> throw new IllegalArgumentException(cmd.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<Integer, TbAbstractSubCtx>> getSubscriptionsBySessionId() {
        return (Map<String, Map<Integer, TbAbstractSubCtx>>) ReflectionTestUtils.getField(service, "subscriptionsBySessionId");
    }

}
