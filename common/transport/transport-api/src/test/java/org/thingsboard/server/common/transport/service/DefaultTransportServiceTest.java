// SPDX-FileCopyrightText: Copyright The Thingsboard Authors
// SPDX-License-Identifier: Apache-2.0
package org.thingsboard.server.common.transport.service;

import com.google.common.util.concurrent.MoreExecutors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.msg.notification.NotificationRuleProcessor;
import org.thingsboard.server.common.stats.StatsFactory;
import org.thingsboard.server.common.transport.DeviceDeletedEvent;
import org.thingsboard.server.common.transport.SessionMsgListener;
import org.thingsboard.server.common.transport.TransportDeviceProfileCache;
import org.thingsboard.server.common.transport.TransportResourceCache;
import org.thingsboard.server.common.transport.TransportTenantProfileCache;
import org.thingsboard.server.common.transport.limits.EntityLimitsCache;
import org.thingsboard.server.common.transport.limits.TransportRateLimitService;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.queue.common.TbRuleEngineProducerService;
import org.thingsboard.server.queue.discovery.PartitionService;
import org.thingsboard.server.queue.discovery.TbServiceInfoProvider;
import org.thingsboard.server.queue.discovery.TopicService;
import org.thingsboard.server.queue.provider.TbQueueProducerProvider;
import org.thingsboard.server.queue.provider.TbTransportQueueFactory;
import org.thingsboard.server.queue.scheduler.SchedulerComponent;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class DefaultTransportServiceTest {

    @Mock
    private PartitionService partitionService;
    @Mock
    private TbTransportQueueFactory queueProvider;
    @Mock
    private TbQueueProducerProvider producerProvider;
    @Mock
    private TbRuleEngineProducerService ruleEngineProducerService;
    @Mock
    private TopicService topicService;
    @Mock
    private TbServiceInfoProvider serviceInfoProvider;
    @Mock
    private StatsFactory statsFactory;
    @Mock
    private TransportDeviceProfileCache deviceProfileCache;
    @Mock
    private TransportTenantProfileCache tenantProfileCache;
    @Mock
    private TransportRateLimitService rateLimitService;
    @Mock
    private SchedulerComponent scheduler;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private TransportResourceCache transportResourceCache;
    @Mock
    private NotificationRuleProcessor notificationRuleProcessor;
    @Mock
    private EntityLimitsCache entityLimitsCache;

    @InjectMocks
    private DefaultTransportService transportService;

    private final TenantId deletedTenantId = TenantId.fromUUID(UUID.randomUUID());
    private final TenantId otherTenantId = TenantId.fromUUID(UUID.randomUUID());

    @BeforeEach
    void setUp() {
        transportService.transportCallbackExecutor = MoreExecutors.newDirectExecutorService();
    }

    @Test
    void tenantDeleteNotifiesSessionsOfThatTenantAsDeviceDeleted() {
        DeviceId deviceA = new DeviceId(UUID.randomUUID());
        DeviceId deviceB = new DeviceId(UUID.randomUUID());
        DeviceId otherTenantDevice = new DeviceId(UUID.randomUUID());
        SessionMsgListener listenerA = registerSession(deletedTenantId, deviceA);
        SessionMsgListener listenerB = registerSession(deletedTenantId, deviceB);
        SessionMsgListener otherTenantListener = registerSession(otherTenantId, otherTenantDevice);

        transportService.processToTransportMsg(tenantDeleteMsg(deletedTenantId));

        verify(listenerA).onDeviceDeleted(deviceA);
        verify(listenerB).onDeviceDeleted(deviceB);
        verify(otherTenantListener, never()).onDeviceDeleted(any());
        verify(eventPublisher).publishEvent(argThat((DeviceDeletedEvent e) -> e != null && deviceA.equals(e.getDeviceId())));
        verify(eventPublisher).publishEvent(argThat((DeviceDeletedEvent e) -> e != null && deviceB.equals(e.getDeviceId())));
        verify(rateLimitService).remove(deletedTenantId);
        verify(partitionService).removeTenant(deletedTenantId);
    }

    @Test
    void tenantDeleteNotifiesEachDeviceOnceWhenItHasSeveralSessions() {
        DeviceId device = new DeviceId(UUID.randomUUID());
        SessionMsgListener firstListener = registerSession(deletedTenantId, device);
        SessionMsgListener secondListener = registerSession(deletedTenantId, device);

        transportService.processToTransportMsg(tenantDeleteMsg(deletedTenantId));

        verify(firstListener).onDeviceDeleted(device);
        verify(secondListener).onDeviceDeleted(device);
        verify(eventPublisher, times(1)).publishEvent(any(DeviceDeletedEvent.class));
    }

    private SessionMsgListener registerSession(TenantId tenantId, DeviceId deviceId) {
        UUID sessionId = UUID.randomUUID();
        TransportProtos.SessionInfoProto sessionInfo = TransportProtos.SessionInfoProto.newBuilder()
                .setSessionIdMSB(sessionId.getMostSignificantBits())
                .setSessionIdLSB(sessionId.getLeastSignificantBits())
                .setTenantIdMSB(tenantId.getId().getMostSignificantBits())
                .setTenantIdLSB(tenantId.getId().getLeastSignificantBits())
                .setDeviceIdMSB(deviceId.getId().getMostSignificantBits())
                .setDeviceIdLSB(deviceId.getId().getLeastSignificantBits())
                .build();
        SessionMsgListener listener = mock(SessionMsgListener.class);
        transportService.registerAsyncSession(sessionInfo, listener);
        return listener;
    }

    private static TransportProtos.ToTransportMsg tenantDeleteMsg(TenantId tenantId) {
        return TransportProtos.ToTransportMsg.newBuilder()
                .setEntityDeleteMsg(TransportProtos.EntityDeleteMsg.newBuilder()
                        .setEntityType(EntityType.TENANT.name())
                        .setEntityIdMSB(tenantId.getId().getMostSignificantBits())
                        .setEntityIdLSB(tenantId.getId().getLeastSignificantBits()))
                .build();
    }

}
