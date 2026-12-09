// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.ws.notification;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.rule.engine.api.NotificationCenter;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.notification.NotificationDeliveryMethod;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.dao.notification.NotificationService;
import org.thingsboard.server.queue.discovery.TbServiceInfoProvider;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.subscription.SubscriptionErrorCode;
import org.thingsboard.server.service.subscription.TbLocalSubscriptionService;
import org.thingsboard.server.service.ws.WebSocketService;
import org.thingsboard.server.service.ws.WebSocketSessionRef;
import org.thingsboard.server.service.ws.notification.cmd.NotificationsCountSubCmd;
import org.thingsboard.server.service.ws.notification.cmd.NotificationsSubCmd;
import org.thingsboard.server.service.ws.notification.cmd.NotificationsUnsubCmd;
import org.thingsboard.server.service.ws.notification.sub.AbstractNotificationSubscription;
import org.thingsboard.server.service.ws.telemetry.cmd.v2.CmdUpdate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class DefaultNotificationCommandsHandlerTest {

    private NotificationService notificationService;
    private TbLocalSubscriptionService localSubscriptionService;
    private WebSocketService wsService;
    private WebSocketSessionRef sessionRef;
    private DefaultNotificationCommandsHandler handler;
    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());

    @BeforeEach
    public void setUp() {
        notificationService = mock();
        localSubscriptionService = mock();
        wsService = mock();
        handler = new DefaultNotificationCommandsHandler(notificationService, localSubscriptionService,
                mock(NotificationCenter.class), mock(TbServiceInfoProvider.class));
        ReflectionTestUtils.setField(handler, "wsService", wsService);

        SecurityUser securityUser = mock();
        when(securityUser.getTenantId()).thenReturn(tenantId);
        when(securityUser.getId()).thenReturn(new UserId(UUID.randomUUID()));
        sessionRef = mock();
        when(sessionRef.getSecurityCtx()).thenReturn(securityUser);
        when(sessionRef.getSessionId()).thenReturn("session");
        when(sessionRef.getTenantId()).thenReturn(tenantId);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    public void rejectsSubscriptionWithNonPositiveCmdId(int cmdId) {
        handler.handleUnreadNotificationsCountSubCmd(sessionRef, new NotificationsCountSubCmd(cmdId));
        handler.handleUnreadNotificationsSubCmd(sessionRef, new NotificationsSubCmd(cmdId, 10, null));

        verify(localSubscriptionService, never()).addSubscription(any(), any());
        verify(wsService, times(2)).sendError(eq(sessionRef), eq(cmdId), eq(SubscriptionErrorCode.BAD_REQUEST), anyString());
    }

    @Test
    public void skipsInitialFetchWhenSubscriptionIsNotRegistered() {
        when(localSubscriptionService.addSubscription(any(), any())).thenReturn(false);
        when(notificationService.findLatestUnreadNotificationsByRecipientIdAndNotificationTypes(any(), any(), any(), any(), anyInt())).thenReturn(new PageData<>());

        handler.handleUnreadNotificationsCountSubCmd(sessionRef, new NotificationsCountSubCmd(1));
        handler.handleUnreadNotificationsSubCmd(sessionRef, new NotificationsSubCmd(2, 10, null));

        verify(localSubscriptionService, times(2)).addSubscription(any(), any());
        verifyNoInteractions(notificationService, wsService);
    }

    @Test
    public void sendsInitialCountWhenSubscriptionIsRegistered() {
        when(localSubscriptionService.addSubscription(any(), any())).thenReturn(true);

        handler.handleUnreadNotificationsCountSubCmd(sessionRef, new NotificationsCountSubCmd(1));

        verify(notificationService).countUnreadNotificationsByRecipientId(any(), eq(NotificationDeliveryMethod.WEB), any());
        verify(wsService).sendUpdate(eq("session"), any(CmdUpdate.class));
    }

    @Test
    public void sendsInitialNotificationsWhenSubscriptionIsRegistered() {
        when(localSubscriptionService.addSubscription(any(), any())).thenReturn(true);
        when(notificationService.findLatestUnreadNotificationsByRecipientIdAndNotificationTypes(any(), any(), any(), any(), anyInt())).thenReturn(new PageData<>());

        handler.handleUnreadNotificationsSubCmd(sessionRef, new NotificationsSubCmd(2, 10, null));

        verify(notificationService).findLatestUnreadNotificationsByRecipientIdAndNotificationTypes(any(), any(), any(), any(), eq(10));
        verify(wsService).sendUpdate(eq("session"), any(CmdUpdate.class));
    }

    @Test
    public void unsubscribeCancelsSubscriptionWithNegatedCmdId() {
        handler.handleUnsubCmd(sessionRef, new NotificationsUnsubCmd(7));

        verify(localSubscriptionService).cancelSubscription(tenantId, "session", -7);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -3})
    public void unsubscribeWithNonPositiveCmdIdIsRejected(int cmdId) {
        handler.handleUnsubCmd(sessionRef, new NotificationsUnsubCmd(cmdId));

        verify(localSubscriptionService, never()).cancelSubscription(any(), anyString(), anyInt());
        verify(wsService).sendError(eq(sessionRef), eq(cmdId), eq(SubscriptionErrorCode.BAD_REQUEST), anyString());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    public void toSubscriptionIdRejectsNonPositiveCmdId(int cmdId) {
        assertThatThrownBy(() -> AbstractNotificationSubscription.toSubscriptionId(cmdId))
                .isInstanceOf(IllegalArgumentException.class);
    }

}
