// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.subscription;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.MoreExecutors;
import org.apache.commons.lang3.RandomStringUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.cache.limits.RateLimitService;
import org.thingsboard.server.cluster.TbClusterService;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.kv.BasicTsKvEntry;
import org.thingsboard.server.common.data.kv.StringDataEntry;
import org.thingsboard.server.common.data.kv.TsKvEntry;
import org.thingsboard.server.common.data.limit.LimitedApi;
import org.thingsboard.server.common.msg.queue.TbCallback;
import org.thingsboard.server.common.msg.queue.TopicPartitionInfo;
import org.thingsboard.server.common.msg.tools.TbRateLimitsException;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.queue.discovery.PartitionService;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.ws.WebSocketService;
import org.thingsboard.server.service.ws.WebSocketSessionRef;
import org.thingsboard.server.service.ws.notification.sub.NotificationsCountSubscription;
import org.thingsboard.server.service.ws.telemetry.sub.TelemetrySubscriptionUpdate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class DefaultTbLocalSubscriptionServiceTest {

    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
    private final DeviceId deviceId = new DeviceId(UUID.randomUUID());

    private ListAppender<ILoggingEvent> testLogAppender;
    private TbLocalSubscriptionService subscriptionService;
    private ListeningExecutorService executorService;
    private WebSocketService webSocketService;
    private RateLimitService rateLimitService;
    private TbClusterService clusterService;

    @BeforeEach
    public void setUp() throws Exception {
        this.executorService = MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(10));

        Logger logger = (Logger) LoggerFactory.getLogger(DefaultTbLocalSubscriptionService.class);
        testLogAppender = new ListAppender<>();
        testLogAppender.start();
        logger.addAppender(testLogAppender);

        rateLimitService = mock();
        when(rateLimitService.checkRateLimit(eq(LimitedApi.WS_SUBSCRIPTIONS), any(Object.class), nullable(String.class))).thenReturn(true);
        PartitionService partitionService = mock();
        when(partitionService.resolve(any(), any(), any())).thenReturn(TopicPartitionInfo.builder().build());
        webSocketService = mock();
        when(webSocketService.hasSession(anyString())).thenReturn(true);
        clusterService = mock();
        subscriptionService = new DefaultTbLocalSubscriptionService(mock(), mock(), mock(), partitionService, clusterService, mock(), webSocketService, rateLimitService);

        ReflectionTestUtils.setField(subscriptionService, "serviceId", "serviceId");
        ReflectionTestUtils.setField(subscriptionService, "subscriptionUpdateExecutor", executorService);
    }

    @AfterEach
    public void tearDown() {
        if (testLogAppender != null) {
            testLogAppender.stop();
            Logger logger = (Logger) LoggerFactory.getLogger(DefaultTbLocalSubscriptionService.class);
            logger.detachAppender(testLogAppender);
        }
        if (executorService != null) {
            executorService.shutdownNow();
        }
    }

    @Test
    public void addSubscriptionConcurrentModificationTest() throws Exception {
        WebSocketSessionRef sessionRef = mock();

        List<ListenableFuture<?>> futures = new ArrayList<>();

        subscriptionService.onCoreStartupMsg(TransportProtos.CoreStartupMsg.newBuilder().addAllPartitions(List.of(0)).getDefaultInstanceForType());
        for (int i = 0; i < 50; i++) {
            futures.add(executorService.submit(() -> subscriptionService.addSubscription(createSubscription(tenantId, deviceId), sessionRef)));
        }
        Futures.allAsList(futures).get();

        List<ILoggingEvent> logs = testLogAppender.list;
        boolean exceptionLogged = logs.stream()
                .filter(event -> event.getThrowableProxy() != null)
                .map(event -> event.getThrowableProxy().getClassName())
                .anyMatch(log -> log.equals("java.util.ConcurrentModificationException"));

        assertFalse(exceptionLogged, "Detected ConcurrentModificationException!");
    }

    @Test
    public void cancelAllSessionSubscriptionsRemovesDataAndNotificationSubscriptionsForSameCmdId() {
        String sessionId = "session";
        WebSocketSessionRef sessionRef = sessionRef(sessionId);

        subscriptionService.addSubscription(timeSeriesSubscription(deviceId, 1, sessionId), sessionRef);
        subscriptionService.addSubscription(notificationsCountSubscription(1, sessionId), sessionRef);
        assertEquals(2, getSubscriptionsByEntityId().size());
        assertEquals(2, ((Map<?, ?>) getSubscriptionsBySessionId().get(sessionId)).size());

        subscriptionService.cancelAllSessionSubscriptions(tenantId, sessionId);

        assertNoEntitySubscriptionsLeft();
    }

    @Test
    public void addSubscriptionWithExistingIdReplacesPreviousSubscription() {
        String sessionId = "session";
        WebSocketSessionRef sessionRef = sessionRef(sessionId);
        DeviceId otherDeviceId = new DeviceId(UUID.randomUUID());

        subscriptionService.addSubscription(timeSeriesSubscription(deviceId, 1, sessionId), sessionRef);
        subscriptionService.addSubscription(timeSeriesSubscription(otherDeviceId, 1, sessionId), sessionRef);

        assertEquals(Set.of(otherDeviceId.getId()), getSubscriptionsByEntityId().keySet());
        verify(clusterService, times(2)).pushMsgToCore(any(), eq(deviceId.getId()), any(), any());

        subscriptionService.cancelAllSessionSubscriptions(tenantId, sessionId);
        assertNoEntitySubscriptionsLeft();
    }

    @Test
    public void addSubscriptionWithExistingIdForSameEntityKeepsOnlyNewSubscription() {
        String sessionId = "session";
        WebSocketSessionRef sessionRef = sessionRef(sessionId);
        TbTimeSeriesSubscription replacement = timeSeriesSubscription(deviceId, 1, sessionId);

        subscriptionService.addSubscription(timeSeriesSubscription(deviceId, 1, sessionId), sessionRef);
        subscriptionService.addSubscription(replacement, sessionRef);

        Set<?> entitySubs = (Set<?>) ReflectionTestUtils.getField(getSubscriptionsByEntityId().get(deviceId.getId()), "subs");
        assertEquals(1, entitySubs.size());
        assertSame(replacement, entitySubs.iterator().next());

        subscriptionService.cancelAllSessionSubscriptions(tenantId, sessionId);
        assertNoSubscriptionsLeft();
    }

    @Test
    public void notificationSubscriptionWithSameCmdIdReplacesPreviousOne() {
        String sessionId = "session";
        WebSocketSessionRef sessionRef = sessionRef(sessionId);

        subscriptionService.addSubscription(notificationsCountSubscription(1, sessionId), sessionRef);
        subscriptionService.addSubscription(notificationsCountSubscription(1, sessionId), sessionRef);

        assertEquals(1, getSubscriptionsByEntityId().size());
        assertEquals(1, ((Map<?, ?>) getSubscriptionsBySessionId().get(sessionId)).size());

        subscriptionService.cancelAllSessionSubscriptions(tenantId, sessionId);
        assertNoSubscriptionsLeft();
    }

    @Test
    public void addSubscriptionForClosedSessionIsSkipped() {
        String sessionId = "closed";
        WebSocketSessionRef sessionRef = sessionRef(sessionId);
        when(webSocketService.hasSession(sessionId)).thenReturn(false);

        assertFalse(subscriptionService.addSubscription(timeSeriesSubscription(deviceId, 1, sessionId), sessionRef));
        assertFalse(subscriptionService.addSubscription(notificationsCountSubscription(1, sessionId), sessionRef));

        assertNoSubscriptionsLeft();
        verify(rateLimitService, never()).checkRateLimit(any(), any(Object.class), nullable(String.class));
    }

    @Test
    public void addSubscriptionIsSkippedWhenSessionClosesDuringRegistration() {
        String sessionId = "closing";
        WebSocketSessionRef sessionRef = sessionRef(sessionId);
        AtomicBoolean sessionOpen = new AtomicBoolean(true);
        when(webSocketService.hasSession(sessionId)).thenAnswer(invocation -> sessionOpen.get());
        when(rateLimitService.checkRateLimit(eq(LimitedApi.WS_SUBSCRIPTIONS), any(Object.class), nullable(String.class))).thenAnswer(invocation -> {
            sessionOpen.set(false);
            subscriptionService.cancelAllSessionSubscriptions(tenantId, sessionId);
            return true;
        });

        assertFalse(subscriptionService.addSubscription(timeSeriesSubscription(deviceId, 1, sessionId), sessionRef));

        assertNoSubscriptionsLeft();
    }

    @Test
    public void rateLimitErrorUsesIdKnownToClient() {
        when(rateLimitService.checkRateLimit(eq(LimitedApi.WS_SUBSCRIPTIONS), any(Object.class), nullable(String.class))).thenReturn(false);
        WebSocketSessionRef notificationsSessionRef = sessionRef(UUID.randomUUID().toString());
        WebSocketSessionRef dataSessionRef = sessionRef(UUID.randomUUID().toString());

        assertThrows(TbRateLimitsException.class, () -> subscriptionService.addSubscription(
                notificationsCountSubscription(5, notificationsSessionRef.getSessionId()), notificationsSessionRef));
        assertThrows(TbRateLimitsException.class, () -> subscriptionService.addSubscription(
                timeSeriesSubscription(deviceId, 7, 3, dataSessionRef.getSessionId()), dataSessionRef));

        verify(webSocketService).sendError(eq(notificationsSessionRef), eq(5), eq(SubscriptionErrorCode.BAD_REQUEST), anyString());
        verify(webSocketService).sendError(eq(dataSessionRef), eq(3), eq(SubscriptionErrorCode.BAD_REQUEST), anyString());
        assertNoSubscriptionsLeft();
    }

    @Test
    public void subscriptionWithoutClientIdIsRejected() {
        NullPointerException e = assertThrows(NullPointerException.class, () -> TbTimeSeriesSubscription.builder()
                .tenantId(tenantId)
                .entityId(deviceId)
                .subscriptionId(1)
                .sessionId("session")
                .build());
        assertEquals("clientId", e.getMessage());
    }

    @Test
    public void userRateLimitErrorUsesIdKnownToClient() {
        when(rateLimitService.checkRateLimit(eq(LimitedApi.WS_SUBSCRIPTIONS), any(Object.class), nullable(String.class)))
                .thenAnswer(invocation -> !(invocation.getArgument(1) instanceof UserId));
        WebSocketSessionRef sessionRef = sessionRef(UUID.randomUUID().toString());
        SecurityUser user = mock();
        when(user.getId()).thenReturn(new UserId(UUID.randomUUID()));
        when(sessionRef.getSecurityCtx()).thenReturn(user);

        TbRateLimitsException e = assertThrows(TbRateLimitsException.class, () -> subscriptionService.addSubscription(
                notificationsCountSubscription(5, sessionRef.getSessionId()), sessionRef));

        assertEquals("Exceeded rate limit for WS subscriptions per user", e.getMessage());
        verify(webSocketService).sendError(eq(sessionRef), eq(5), eq(SubscriptionErrorCode.BAD_REQUEST), anyString());
        assertNoSubscriptionsLeft();
    }

    private WebSocketSessionRef sessionRef(String sessionId) {
        WebSocketSessionRef sessionRef = mock();
        when(sessionRef.getSessionId()).thenReturn(sessionId);
        return sessionRef;
    }

    private TbTimeSeriesSubscription timeSeriesSubscription(EntityId entityId, int subscriptionId, String sessionId) {
        return timeSeriesSubscription(entityId, subscriptionId, subscriptionId, sessionId);
    }

    private TbTimeSeriesSubscription timeSeriesSubscription(EntityId entityId, int subscriptionId, int clientId, String sessionId) {
        return TbTimeSeriesSubscription.builder()
                .tenantId(tenantId)
                .entityId(entityId)
                .subscriptionId(subscriptionId)
                .clientId(clientId)
                .sessionId(sessionId)
                .keyStates(Map.of("temperature", 0L))
                .build();
    }

    private NotificationsCountSubscription notificationsCountSubscription(int cmdId, String sessionId) {
        return NotificationsCountSubscription.builder()
                .tenantId(tenantId)
                .entityId(new UserId(UUID.randomUUID()))
                .cmdId(cmdId)
                .sessionId(sessionId)
                .build();
    }

    @SuppressWarnings("unchecked")
    private Map<UUID, ?> getSubscriptionsByEntityId() {
        return (Map<UUID, ?>) ReflectionTestUtils.getField(subscriptionService, "subscriptionsByEntityId");
    }

    private void assertNoEntitySubscriptionsLeft() {
        Map<UUID, ?> subscriptionsByEntityId = getSubscriptionsByEntityId();
        assertTrue(subscriptionsByEntityId.isEmpty(), "Subscriptions left: " + subscriptionsByEntityId.keySet());
    }

    private Map<?, ?> getSubscriptionsBySessionId() {
        return (Map<?, ?>) ReflectionTestUtils.getField(subscriptionService, "subscriptionsBySessionId");
    }

    private void assertNoSubscriptionsLeft() {
        assertNoEntitySubscriptionsLeft();
        Map<?, ?> subscriptionsBySessionId = getSubscriptionsBySessionId();
        assertTrue(subscriptionsBySessionId.isEmpty(), "Sessions left: " + subscriptionsBySessionId.keySet());
    }

    private TbSubscription<?> createSubscription(TenantId tenantId, EntityId entityId) {
        Map<String, Long> keys = new HashMap<>();
        for (int i = 0; i < 50; i++) {
            keys.put(RandomStringUtils.secure().nextAlphanumeric(5), 1L);
        }
        return TbAttributeSubscription.builder()
                .tenantId(tenantId)
                .entityId(entityId)
                .subscriptionId(1)
                .clientId(1)
                .sessionId(RandomStringUtils.secure().nextAlphanumeric(5))
                .keyStates(keys)
                .build();
    }

    @Test
    public void updateOldTelemetryTest() {
        WebSocketSessionRef sessionRef = mock();

        String key = "temperature";
        long ts = 1237465456L;

        Map<String, Long> keyStates = new HashMap<>();
        keyStates.put(key, ts);

        AtomicReference<TelemetrySubscriptionUpdate> capturedUpdate = new AtomicReference<>();
        TbTimeSeriesSubscription tsSubscription = TbTimeSeriesSubscription.builder()
                .tenantId(tenantId)
                .entityId(deviceId)
                .subscriptionId(2)
                .clientId(2)
                .sessionId(RandomStringUtils.secure().nextAlphanumeric(5))
                .keyStates(keyStates)
                .allKeys(true)
                .latestValues(true)
                .updateProcessor((subscription, update) -> capturedUpdate.set(update))
                .build();

        subscriptionService.addSubscription(tsSubscription, sessionRef);

        // Send telemetry with ts == stateTs
        TsKvEntry kv = new BasicTsKvEntry(ts, new StringDataEntry(key, "42"));
        subscriptionService.onTimeSeriesUpdate(deviceId, List.of(kv), mock(TbCallback.class));

        await().atMost(5, TimeUnit.SECONDS)
                .pollInterval(5, TimeUnit.MILLISECONDS)
                .untilAsserted(() -> {
                    TelemetrySubscriptionUpdate update = capturedUpdate.get();
                    assertNotNull(update);
                    assertTrue(update.getLatestValues().containsKey(key));
                });
    }

}
