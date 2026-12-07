// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.service.ws.notification;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.rule.engine.api.NotificationCenter;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.dao.notification.NotificationService;
import org.thingsboard.server.queue.discovery.TbServiceInfoProvider;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.subscription.SubscriptionErrorCode;
import org.thingsboard.server.service.subscription.TbLocalSubscriptionService;
import org.thingsboard.server.service.ws.WebSocketService;
import org.thingsboard.server.service.ws.WebSocketSessionRef;
import org.thingsboard.server.service.ws.notification.cmd.NotificationsCountSubCmd;
import org.thingsboard.server.service.ws.notification.cmd.NotificationsUnsubCmd;
import org.thingsboard.server.service.ws.notification.sub.AbstractNotificationSubscription;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class DefaultNotificationCommandsHandlerTest {

    private TbLocalSubscriptionService localSubscriptionService;
    private WebSocketService wsService;
    private WebSocketSessionRef sessionRef;
    private DefaultNotificationCommandsHandler handler;

    @BeforeEach
    public void setUp() {
        localSubscriptionService = mock();
        wsService = mock();
        handler = new DefaultNotificationCommandsHandler(mock(NotificationService.class), localSubscriptionService,
                mock(NotificationCenter.class), mock(TbServiceInfoProvider.class));
        ReflectionTestUtils.setField(handler, "wsService", wsService);

        SecurityUser securityUser = mock();
        when(securityUser.getTenantId()).thenReturn(TenantId.fromUUID(UUID.randomUUID()));
        when(securityUser.getId()).thenReturn(new UserId(UUID.randomUUID()));
        sessionRef = mock();
        when(sessionRef.getSecurityCtx()).thenReturn(securityUser);
        when(sessionRef.getSessionId()).thenReturn("session");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    public void rejectsSubscriptionWithNonPositiveCmdId(int cmdId) {
        handler.handleUnreadNotificationsCountSubCmd(sessionRef, new NotificationsCountSubCmd(cmdId));

        verify(localSubscriptionService, never()).addSubscription(any(), any());
        verify(wsService).sendError(eq(sessionRef), eq(cmdId), eq(SubscriptionErrorCode.BAD_REQUEST), anyString());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -3})
    public void unsubscribeWithNonPositiveCmdIdCancelsNothing(int cmdId) {
        handler.handleUnsubCmd(sessionRef, new NotificationsUnsubCmd(cmdId));

        verify(localSubscriptionService, never()).cancelSubscription(any(), anyString(), anyInt());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    public void toSubscriptionIdRejectsNonPositiveCmdId(int cmdId) {
        assertThatThrownBy(() -> AbstractNotificationSubscription.toSubscriptionId(cmdId))
                .isInstanceOf(IllegalArgumentException.class);
    }

}
