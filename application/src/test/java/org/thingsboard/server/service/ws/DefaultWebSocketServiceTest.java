// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.ws;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.dao.attributes.AttributesService;
import org.thingsboard.server.dao.tenant.TbTenantProfileCache;
import org.thingsboard.server.dao.timeseries.TimeseriesService;
import org.thingsboard.server.queue.discovery.TbServiceInfoProvider;
import org.thingsboard.server.service.log.LogStreamDispatcher;
import org.thingsboard.server.service.security.AccessValidator;
import org.thingsboard.server.service.security.ValidationResult;
import org.thingsboard.server.service.security.model.SecurityUser;
import org.thingsboard.server.service.security.model.UserPrincipal;
import org.thingsboard.server.service.security.permission.AccessControlService;
import org.thingsboard.server.service.subscription.TbEntityDataSubscriptionService;
import org.thingsboard.server.service.subscription.TbLocalSubscriptionService;
import org.thingsboard.server.service.ws.log.cmd.LogsSubscriptionCmd;
import org.thingsboard.server.service.ws.log.cmd.LogsUnsubscribeCmd;
import org.thingsboard.server.service.ws.notification.NotificationCommandsHandler;
import org.thingsboard.server.service.ws.telemetry.cmd.v1.AttributesSubscriptionCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v1.SubscriptionCmd;
import org.thingsboard.server.service.ws.telemetry.cmd.v1.TimeseriesSubscriptionCmd;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willReturn;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class DefaultWebSocketServiceTest {

    DefaultWebSocketService service;
    TbTenantProfileCache tenantProfileCache;
    WebSocketMsgEndpoint msgEndpoint;
    TbLocalSubscriptionService localSubscriptionService;
    AccessValidator accessValidator;
    LogStreamDispatcher logStreamDispatcher;

    private static final TenantId TENANT_ID = TenantId.fromUUID(UUID.randomUUID());
    private static final String SESSION_ID = "session-1";
    private static final int SUB_ID_SEQ_START = 10;
    private static final int FIRST_SUB_ID = SUB_ID_SEQ_START + 1;
    private static final String DEVICE_ID = UUID.randomUUID().toString();

    private int approvedCallbacks;

    @BeforeEach
    void setUp() {
        tenantProfileCache = mock(TbTenantProfileCache.class);
        msgEndpoint = mock(WebSocketMsgEndpoint.class);
        localSubscriptionService = mock(TbLocalSubscriptionService.class);
        accessValidator = mock(AccessValidator.class);
        logStreamDispatcher = mock(LogStreamDispatcher.class);
        AttributesService attributesService = mock(AttributesService.class);
        willReturn(Futures.immediateFuture(List.of())).given(attributesService).find(any(), any(), any(AttributeScope.class), anyCollection());
        willReturn(Futures.immediateFuture(List.of())).given(attributesService).findAll(any(), any(), any(AttributeScope.class));
        TimeseriesService tsService = mock(TimeseriesService.class);
        willReturn(Futures.immediateFuture(List.of())).given(tsService).findLatest(any(), any(), anyCollection());
        willReturn(Futures.immediateFuture(List.of())).given(tsService).findAllLatest(any(), any());

        service = new DefaultWebSocketService(
                localSubscriptionService,
                mock(TbEntityDataSubscriptionService.class),
                mock(NotificationCommandsHandler.class),
                msgEndpoint,
                accessValidator,
                mock(AccessControlService.class),
                attributesService,
                tsService,
                mock(TbServiceInfoProvider.class),
                tenantProfileCache,
                logStreamDispatcher
        );
        ReflectionTestUtils.setField(service, "pingTimeout", 30000L);
        service.init();
    }

    @AfterEach
    void tearDown() {
        service.shutdownExecutor();
    }

    // Regression test: publicUserSubscriptionsMap must be keyed by TenantId, not UserId(NULL_UUID).
    // With the old UserId(NULL_UUID) key, all tenants shared one global subscription counter.
    @Test
    void processSubscription_publicUserSubscriptionsMap_isPerTenantNotGlobal() throws Exception {
        int maxPublicSubscriptions = 2;

        TenantId tenant1 = TenantId.fromUUID(UUID.randomUUID());
        TenantProfile profile1 = new TenantProfile();
        profile1.createDefaultTenantProfileData();
        profile1.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(maxPublicSubscriptions);
        willReturn(profile1).given(tenantProfileCache).get(tenant1);

        TenantId tenant2 = TenantId.fromUUID(UUID.randomUUID());
        TenantProfile profile2 = new TenantProfile();
        profile2.createDefaultTenantProfileData();
        profile2.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(maxPublicSubscriptions);
        willReturn(profile2).given(tenantProfileCache).get(tenant2);

        // tenant1 fills up its quota
        for (int i = 0; i < maxPublicSubscriptions; i++) {
            assertThat(service.processSubscription(mockPublicSessionRef(tenant1, "t1-session-" + i), subscriptionCmd(i)))
                    .as("tenant1 subscription %d should be accepted", i + 1)
                    .isTrue();
        }

        // tenant2 must have its own independent quota — this was the bug:
        // with UserId(NULL_UUID) as key all tenants shared one counter, so tenant2 would be blocked here
        for (int i = 0; i < maxPublicSubscriptions; i++) {
            assertThat(service.processSubscription(mockPublicSessionRef(tenant2, "t2-session-" + i), subscriptionCmd(i)))
                    .as("tenant2 subscription %d should not be affected by tenant1's subscriptions", i + 1)
                    .isTrue();
        }

        // tenant1's (maxPublicSubscriptions + 1)-th subscription must be rejected
        assertThat(service.processSubscription(mockPublicSessionRef(tenant1, "t1-session-over"), subscriptionCmd(99)))
                .as("tenant1 should be rejected after exceeding its limit")
                .isFalse();

        // Verify that publicUserSubscriptionsMap has separate entries per tenant
        @SuppressWarnings("unchecked")
        ConcurrentMap<TenantId, Set<String>> publicUserSubscriptionsMap =
                (ConcurrentMap<TenantId, Set<String>>) ReflectionTestUtils.getField(service, "publicUserSubscriptionsMap");

        assertThat(publicUserSubscriptionsMap).as("map should contain tenant1").containsKey(tenant1);
        assertThat(publicUserSubscriptionsMap).as("map should contain tenant2").containsKey(tenant2);
        assertThat(publicUserSubscriptionsMap).as("map must not have a single NULL_UUID entry for all tenants")
                .doesNotContainKey(TenantId.fromUUID(EntityId.NULL_UUID));

        assertThat(publicUserSubscriptionsMap.get(tenant1))
                .as("tenant1 should have exactly %d subscriptions", maxPublicSubscriptions)
                .hasSize(maxPublicSubscriptions);
        assertThat(publicUserSubscriptionsMap.get(tenant2))
                .as("tenant2 should have exactly %d subscriptions", maxPublicSubscriptions)
                .hasSize(maxPublicSubscriptions);
    }

    @Test
    void processSubscription_publicUserSubscriptionsMap_subscriptionIdFormat() {
        int maxPublicSubscriptions = 5;
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        profile.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(maxPublicSubscriptions);
        willReturn(profile).given(tenantProfileCache).get(tenantId);

        String sessionId = "my-session-id";
        int cmdId = 42;
        WebSocketSessionRef sessionRef = mockPublicSessionRef(tenantId, sessionId);
        service.processSubscription(sessionRef, subscriptionCmd(cmdId));

        @SuppressWarnings("unchecked")
        ConcurrentMap<TenantId, Set<String>> publicUserSubscriptionsMap =
                (ConcurrentMap<TenantId, Set<String>>) ReflectionTestUtils.getField(service, "publicUserSubscriptionsMap");

        Set<String> subs = publicUserSubscriptionsMap.get(tenantId);
        assertThat(subs).hasSize(1);
        assertThat(subs.iterator().next()).isEqualTo("[" + sessionId + "]:[ATTRIBUTES]:[" + cmdId + "]");
    }

    @Test
    void processSubscription_unsubscribe_removesEntryFromPublicUserSubscriptionsMap() {
        int maxPublicSubscriptions = 5;
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        profile.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(maxPublicSubscriptions);
        willReturn(profile).given(tenantProfileCache).get(tenantId);

        String sessionId = "session-1";
        int cmdId = 1;
        WebSocketSessionRef sessionRef = mockPublicSessionRef(tenantId, sessionId);

        service.processSubscription(sessionRef, subscriptionCmd(cmdId));

        @SuppressWarnings("unchecked")
        ConcurrentMap<TenantId, Set<String>> publicUserSubscriptionsMap =
                (ConcurrentMap<TenantId, Set<String>>) ReflectionTestUtils.getField(service, "publicUserSubscriptionsMap");
        assertThat(publicUserSubscriptionsMap.get(tenantId)).hasSize(1);

        AttributesSubscriptionCmd unsubCmd = subscriptionCmd(cmdId);
        unsubCmd.setUnsubscribe(true);
        service.processSubscription(sessionRef, unsubCmd);

        assertThat(publicUserSubscriptionsMap.get(tenantId)).isEmpty();
    }

    @Test
    void processSubscription_unsubscribe_freesSlotForNewSubscription() {
        int maxPublicSubscriptions = 1;
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        profile.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(maxPublicSubscriptions);
        willReturn(profile).given(tenantProfileCache).get(tenantId);

        WebSocketSessionRef sessionRef = mockPublicSessionRef(tenantId, "session-1");
        service.processSubscription(sessionRef, subscriptionCmd(1));

        // slot is full — second subscription on same session should be rejected
        assertThat(service.processSubscription(sessionRef, subscriptionCmd(2))).isFalse();

        // unsubscribe cmd 1 to free the slot
        AttributesSubscriptionCmd unsubCmd = subscriptionCmd(1);
        unsubCmd.setUnsubscribe(true);
        service.processSubscription(sessionRef, unsubCmd);

        // now a new subscription should succeed
        assertThat(service.processSubscription(sessionRef, subscriptionCmd(3)))
                .as("new subscription should succeed after unsubscribe freed the slot")
                .isTrue();
    }

    @Test
    void processSessionClose_removesAllSessionSubscriptionsFromPublicUserSubscriptionsMap() {
        int maxPublicSubscriptions = 10;
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        profile.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(maxPublicSubscriptions);
        willReturn(profile).given(tenantProfileCache).get(tenantId);

        String sessionId = "closing-session";
        WebSocketSessionRef sessionRef = mockPublicSessionRef(tenantId, sessionId);

        service.processSubscription(sessionRef, subscriptionCmd(1));
        service.processSubscription(sessionRef, subscriptionCmd(2));
        service.processSubscription(sessionRef, subscriptionCmd(3));

        @SuppressWarnings("unchecked")
        ConcurrentMap<TenantId, Set<String>> publicUserSubscriptionsMap =
                (ConcurrentMap<TenantId, Set<String>>) ReflectionTestUtils.getField(service, "publicUserSubscriptionsMap");
        assertThat(publicUserSubscriptionsMap.get(tenantId)).hasSize(3);

        service.processSessionClose(sessionRef);

        assertThat(publicUserSubscriptionsMap.get(tenantId)).isEmpty();
    }

    @Test
    void processSessionClose_onlyRemovesClosedSessionSubscriptions() {
        int maxPublicSubscriptions = 10;
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        profile.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(maxPublicSubscriptions);
        willReturn(profile).given(tenantProfileCache).get(tenantId);

        WebSocketSessionRef session1 = mockPublicSessionRef(tenantId, "session-1");
        WebSocketSessionRef session2 = mockPublicSessionRef(tenantId, "session-2");

        service.processSubscription(session1, subscriptionCmd(1));
        service.processSubscription(session1, subscriptionCmd(2));
        service.processSubscription(session2, subscriptionCmd(1));

        @SuppressWarnings("unchecked")
        ConcurrentMap<TenantId, Set<String>> publicUserSubscriptionsMap =
                (ConcurrentMap<TenantId, Set<String>>) ReflectionTestUtils.getField(service, "publicUserSubscriptionsMap");
        assertThat(publicUserSubscriptionsMap.get(tenantId)).hasSize(3);

        service.processSessionClose(session1);

        Set<String> remaining = publicUserSubscriptionsMap.get(tenantId);
        assertThat(remaining).hasSize(1);
        assertThat(remaining).allMatch(subId -> subId.startsWith("[session-2]"));
    }

    @ParameterizedTest
    @MethodSource("legacySubscribeCmds")
    void legacyUnsubscribeCancelsSubscriptionIdRegisteredForCmdId(IntFunction<SubscriptionCmd> subscribeCmd) {
        WebSocketSessionRef sessionRef = establishedSession();
        subscribe(sessionRef, subscribeCmd.apply(5), 1);

        handleCmd(sessionRef, unsubscribe(subscribeCmd.apply(5)));

        verify(localSubscriptionService).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID);
    }

    @Test
    void logsUnsubscribeCancelsSubscriptionIdRegisteredForCmdId() {
        WebSocketSessionRef sessionRef = establishedSession();
        handleCmd(sessionRef, logsCmd(5));
        approveAccess();

        handleCmd(sessionRef, new LogsUnsubscribeCmd(5));

        verify(localSubscriptionService).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID);
    }

    @Test
    void unsubscribeWithoutRegisteredCmdIdCancelsNothing() {
        WebSocketSessionRef sessionRef = establishedSession();

        handleCmd(sessionRef, unsubscribe(attributesCmd(11, "temperature")));
        handleCmd(sessionRef, unsubscribe(timeseriesCmd(11, "temperature")));
        handleCmd(sessionRef, new LogsUnsubscribeCmd(11));

        verify(localSubscriptionService, never()).cancelSubscription(any(), any(), anyInt());
    }

    @ParameterizedTest
    @MethodSource("legacySubscribeCmds")
    void resubscribeWithSameCmdIdCancelsPreviousSubscription(IntFunction<SubscriptionCmd> subscribeCmd) {
        WebSocketSessionRef sessionRef = establishedSession();
        subscribe(sessionRef, subscribeCmd.apply(5), 1);
        subscribe(sessionRef, subscribeCmd.apply(5), 2);

        verify(localSubscriptionService).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID);
        verify(localSubscriptionService, never()).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID + 1);
    }

    @Test
    void sameCmdIdInDifferentCommandTypesKeepsBothSubscriptions() {
        WebSocketSessionRef sessionRef = establishedSession();
        subscribe(sessionRef, attributesCmd(5, "temperature"), 1);
        subscribe(sessionRef, timeseriesCmd(5, "temperature"), 2);
        verify(localSubscriptionService, never()).cancelSubscription(any(), any(), anyInt());

        handleCmd(sessionRef, unsubscribe(timeseriesCmd(5, "temperature")));
        verify(localSubscriptionService).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID + 1);

        handleCmd(sessionRef, unsubscribe(attributesCmd(5, "temperature")));
        verify(localSubscriptionService).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID);
    }

    @ParameterizedTest
    @MethodSource("legacySubscribeCmds")
    void subscriptionCompletingAfterSessionCloseIsNotRegistered(IntFunction<SubscriptionCmd> subscribeCmd) {
        WebSocketSessionRef sessionRef = establishedSession();
        handleCmd(sessionRef, subscribeCmd.apply(5));
        service.handleSessionEvent(sessionRef, SessionEvent.onClosed());
        approveAccess();

        awaitPendingCallbacks();
        verify(localSubscriptionService, never()).addSubscription(any(), any());

        service.handleSessionEvent(sessionRef, SessionEvent.onEstablished());
        handleCmd(sessionRef, unsubscribe(subscribeCmd.apply(5)));

        verify(localSubscriptionService, never()).cancelSubscription(any(), any(), anyInt());
    }

    @Test
    void logsResubscribeWithSameCmdIdCancelsPreviousSubscription() {
        WebSocketSessionRef sessionRef = establishedSession();
        handleCmd(sessionRef, logsCmd(5));
        approveAccess();
        handleCmd(sessionRef, logsCmd(5));
        approveAccess();

        verify(localSubscriptionService).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID);
        verify(localSubscriptionService, never()).cancelSubscription(TENANT_ID, SESSION_ID, FIRST_SUB_ID + 1);
    }

    @Test
    void logsSubscriptionCompletingAfterSessionCloseIsNotStarted() {
        WebSocketSessionRef sessionRef = establishedSession();
        handleCmd(sessionRef, logsCmd(5));
        service.handleSessionEvent(sessionRef, SessionEvent.onClosed());
        approveAccess();

        verifyNoInteractions(logStreamDispatcher);
    }

    @Test
    void quotaCountsSameCmdIdOfDifferentCommandTypesSeparately() {
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        profile.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerPublicUser(2);
        willReturn(profile).given(tenantProfileCache).get(TENANT_ID);
        WebSocketSessionRef sessionRef = mockPublicSessionRef(TENANT_ID, SESSION_ID);

        assertThat(service.processSubscription(sessionRef, attributesCmd(1, "temperature"))).isTrue();
        assertThat(service.processSubscription(sessionRef, timeseriesCmd(1, "temperature"))).isTrue();
        assertThat(service.processSubscription(sessionRef, attributesCmd(2, "temperature"))).isFalse();
    }

    @Test
    void regularUserUnsubscribeFreesSlotForNewSubscription() {
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        profile.getDefaultProfileConfiguration().setMaxWsSubscriptionsPerRegularUser(1);
        willReturn(profile).given(tenantProfileCache).get(TENANT_ID);
        WebSocketSessionRef sessionRef = mockPublicSessionRef(TENANT_ID, SESSION_ID);
        SecurityUser user = sessionRef.getSecurityCtx();
        willReturn(new UserId(UUID.randomUUID())).given(user).getId();
        willReturn(new UserPrincipal(UserPrincipal.Type.USER_NAME, "user@example.com")).given(user).getUserPrincipal();

        assertThat(service.processSubscription(sessionRef, attributesCmd(1, "temperature"))).isTrue();
        service.processSubscription(sessionRef, unsubscribe(attributesCmd(1, "temperature")));

        assertThat(service.processSubscription(sessionRef, attributesCmd(2, "temperature"))).isTrue();
    }

    static Stream<Arguments> legacySubscribeCmds() {
        return Stream.of(
                Arguments.of(Named.<IntFunction<SubscriptionCmd>>of("attributes by keys", cmdId -> attributesCmd(cmdId, "temperature"))),
                Arguments.of(Named.<IntFunction<SubscriptionCmd>>of("all attributes", cmdId -> attributesCmd(cmdId, null))),
                Arguments.of(Named.<IntFunction<SubscriptionCmd>>of("time series by keys", cmdId -> timeseriesCmd(cmdId, "temperature"))),
                Arguments.of(Named.<IntFunction<SubscriptionCmd>>of("all time series", cmdId -> timeseriesCmd(cmdId, null)))
        );
    }

    private WebSocketSessionRef establishedSession() {
        TenantProfile profile = new TenantProfile();
        profile.createDefaultTenantProfileData();
        willReturn(profile).given(tenantProfileCache).get(TENANT_ID);
        WebSocketSessionRef sessionRef = mockPublicSessionRef(TENANT_ID, SESSION_ID);
        AtomicInteger subIdSeq = new AtomicInteger(SUB_ID_SEQ_START);
        given(sessionRef.nextSubscriptionId()).willAnswer(invocation -> subIdSeq.incrementAndGet());
        service.handleSessionEvent(sessionRef, SessionEvent.onEstablished());
        return sessionRef;
    }

    private void handleCmd(WebSocketSessionRef sessionRef, WsCmd cmd) {
        service.handleCommands(sessionRef, new WsCommandsWrapper(null, List.of(cmd)));
    }

    private void subscribe(WebSocketSessionRef sessionRef, SubscriptionCmd cmd, int expectedSubscriptions) {
        handleCmd(sessionRef, cmd);
        approveAccess();
        verify(localSubscriptionService, timeout(5000).times(expectedSubscriptions)).addSubscription(any(), any());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void approveAccess() {
        ArgumentCaptor<FutureCallback> callback = ArgumentCaptor.forClass(FutureCallback.class);
        verify(accessValidator, atLeastOnce()).validate(any(), any(), any(), callback.capture());
        List<FutureCallback> callbacks = callback.getAllValues();
        callbacks.subList(approvedCallbacks, callbacks.size()).forEach(c -> c.onSuccess(ValidationResult.ok(null)));
        approvedCallbacks = callbacks.size();
    }

    private void awaitPendingCallbacks() {
        ForkJoinPool executor = (ForkJoinPool) ReflectionTestUtils.getField(service, "executor");
        assertThat(executor.awaitQuiescence(5, TimeUnit.SECONDS)).isTrue();
    }

    private static LogsSubscriptionCmd logsCmd(int cmdId) {
        return new LogsSubscriptionCmd(cmdId, "DEVICE", DEVICE_ID, 0);
    }

    private static SubscriptionCmd unsubscribe(SubscriptionCmd cmd) {
        cmd.setUnsubscribe(true);
        return cmd;
    }

    private static AttributesSubscriptionCmd attributesCmd(int cmdId, String keys) {
        AttributesSubscriptionCmd cmd = new AttributesSubscriptionCmd();
        fillDeviceCmd(cmd, cmdId, keys);
        cmd.setScope("SERVER_SCOPE");
        return cmd;
    }

    private static TimeseriesSubscriptionCmd timeseriesCmd(int cmdId, String keys) {
        TimeseriesSubscriptionCmd cmd = new TimeseriesSubscriptionCmd();
        fillDeviceCmd(cmd, cmdId, keys);
        cmd.setScope("LATEST_TELEMETRY");
        return cmd;
    }

    private static void fillDeviceCmd(SubscriptionCmd cmd, int cmdId, String keys) {
        cmd.setCmdId(cmdId);
        cmd.setEntityType("DEVICE");
        cmd.setEntityId(DEVICE_ID);
        cmd.setKeys(keys);
    }

    private WebSocketSessionRef mockPublicSessionRef(TenantId tenantId, String sessionId) {
        CustomerId customerId = new CustomerId(UUID.randomUUID());
        SecurityUser securityUser = mock(SecurityUser.class);
        willReturn(tenantId).given(securityUser).getTenantId();
        willReturn(customerId).given(securityUser).getCustomerId();
        willReturn(new UserId(EntityId.NULL_UUID)).given(securityUser).getId();
        willReturn(true).given(securityUser).isCustomerUser();
        willReturn(new UserPrincipal(UserPrincipal.Type.PUBLIC_ID, customerId.toString())).given(securityUser).getUserPrincipal();

        WebSocketSessionRef ref = mock(WebSocketSessionRef.class);
        willReturn(securityUser).given(ref).getSecurityCtx();
        willReturn(sessionId).given(ref).getSessionId();
        return ref;
    }

    private AttributesSubscriptionCmd subscriptionCmd(int cmdId) {
        AttributesSubscriptionCmd cmd = new AttributesSubscriptionCmd();
        cmd.setCmdId(cmdId);
        return cmd;
    }

}
