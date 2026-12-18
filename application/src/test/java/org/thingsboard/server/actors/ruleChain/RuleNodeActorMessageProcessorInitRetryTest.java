// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.actors.ruleChain;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.rule.engine.api.TbContext;
import org.thingsboard.rule.engine.api.TbNode;
import org.thingsboard.rule.engine.api.TbNodeConfiguration;
import org.thingsboard.rule.engine.api.TbNodeException;
import org.thingsboard.server.actors.ActorSystemContext;
import org.thingsboard.server.actors.TbActorCtx;
import org.thingsboard.server.actors.TbActorException;
import org.thingsboard.server.actors.TbRuleNodeUpdateException;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.RuleNodeId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.plugin.ComponentLifecycleEvent;
import org.thingsboard.server.common.data.plugin.ComponentLifecycleState;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.notification.NotificationRuleProcessor;
import org.thingsboard.server.common.msg.queue.PartitionChangeMsg;
import org.thingsboard.server.common.msg.queue.ServiceType;
import org.thingsboard.server.dao.rule.RuleChainService;
import org.thingsboard.server.service.component.ComponentDiscoveryService;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.longThat;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * a rule node whose initialization failed on actor start, rule node update or partition change (e.g. cache
 * "CLUSTERDOWN" or an unreachable external broker) must retry initialization instead of staying inactive forever.
 */
class RuleNodeActorMessageProcessorInitRetryTest {

    private static final TenantId TENANT_ID = TenantId.fromUUID(UUID.randomUUID());
    private static final RuleNodeId RULE_NODE_ID = new RuleNodeId(UUID.randomUUID());

    static final AtomicInteger initFailuresLeft = new AtomicInteger();
    static final AtomicInteger initAttempts = new AtomicInteger();
    static volatile boolean unrecoverableFailure;

    private ActorSystemContext systemContext;
    private TbActorCtx selfActor;
    private RuleChainService ruleChainService;

    @BeforeEach
    void setUp() {
        initFailuresLeft.set(0);
        initAttempts.set(0);
        unrecoverableFailure = false;

        systemContext = mock(ActorSystemContext.class);
        selfActor = mock(TbActorCtx.class);

        ruleChainService = mock(RuleChainService.class);
        when(ruleChainService.findRuleNodeById(TENANT_ID, RULE_NODE_ID)).thenReturn(ruleNodeWithConfig("initial"));
        ComponentDiscoveryService componentService = mock(ComponentDiscoveryService.class);
        when(componentService.getRuleNodeInfo(anyString())).thenReturn(Optional.empty());

        when(systemContext.getRuleChainService()).thenReturn(ruleChainService);
        when(systemContext.getComponentService()).thenReturn(componentService);
        when(systemContext.isRuleNodeInitRetryEnabled()).thenReturn(true);
        when(systemContext.getRuleNodeInitRetryInitialDelayMs()).thenReturn(5000L);
        when(systemContext.getRuleNodeInitRetryMaxDelayMs()).thenReturn(60000L);
    }

    @Test
    void failedInitOnPartitionChangeIsRetriedUntilNodeIsActive() throws Exception {
        initFailuresLeft.set(2);
        var processor = createProcessor();

        assertThatThrownBy(() -> processor.onPartitionChangeMsg(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE)))
                .isInstanceOf(TbNodeException.class);
        verify(systemContext).scheduleMsgWithDelay(selfActor, RuleNodeInitRetryMsg.INSTANCE, 5000L);
        assertNodeInactive(processor);

        clearInvocations(systemContext);
        assertThatThrownBy(processor::onInitRetryMsg).isInstanceOf(TbNodeException.class);
        verify(systemContext).scheduleMsgWithDelay(selfActor, RuleNodeInitRetryMsg.INSTANCE, 10000L); // backoff

        clearInvocations(systemContext);
        processor.onInitRetryMsg();
        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
        assertThat(initAttempts.get()).isEqualTo(3);
        assertThat(stateOf(processor)).isEqualTo(ComponentLifecycleState.ACTIVE);
    }

    @Test
    void retryDelayIsCappedByMaxDelay() throws Exception {
        initFailuresLeft.set(100);
        var processor = createProcessor();

        assertThatThrownBy(() -> processor.onPartitionChangeMsg(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE)));
        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(processor::onInitRetryMsg);
        }
        verify(systemContext).scheduleMsgWithDelay(selfActor, RuleNodeInitRetryMsg.INSTANCE, 40000L);
        verify(systemContext, atLeast(3)).scheduleMsgWithDelay(selfActor, RuleNodeInitRetryMsg.INSTANCE, 60000L);
        verify(systemContext, never()).scheduleMsgWithDelay(eq(selfActor), eq(RuleNodeInitRetryMsg.INSTANCE), longThat(d -> d > 60000L));
    }

    @Test
    void unrecoverableInitFailureIsNotRetried() {
        initFailuresLeft.set(1);
        unrecoverableFailure = true;
        var processor = createProcessor();

        assertThatThrownBy(() -> processor.onPartitionChangeMsg(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE)));

        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
    }

    @Test
    void retryIsNotScheduledWhenDisabled() {
        when(systemContext.isRuleNodeInitRetryEnabled()).thenReturn(false);
        initFailuresLeft.set(1);
        var processor = createProcessor();

        assertThatThrownBy(() -> processor.onPartitionChangeMsg(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE)));

        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
    }

    @Test
    void retryIsSkippedWhenNodeWasAlreadyStartedByAnotherEvent() throws Exception {
        initFailuresLeft.set(1);
        var processor = createProcessor();
        assertThatThrownBy(() -> processor.onPartitionChangeMsg(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE)));

        processor.onPartitionChangeMsg(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE)); // next partition change starts the node
        assertThat(initAttempts.get()).isEqualTo(2);

        processor.onInitRetryMsg();
        assertThat(initAttempts.get()).isEqualTo(2); // no re-initialization of an active node
    }

    @Test
    void failedRestartOnUpdateKeepsTheActorAndIsRetried() throws Exception {
        var processor = createProcessor();
        processor.start(null);
        assertThat(stateOf(processor)).isEqualTo(ComponentLifecycleState.ACTIVE);

        initFailuresLeft.set(1);
        when(ruleChainService.findRuleNodeById(TENANT_ID, RULE_NODE_ID)).thenReturn(ruleNodeWithConfig("changed"));
        assertThatThrownBy(() -> processor.onUpdate(null))
                .isInstanceOf(TbNodeException.class) // not TbRuleNodeUpdateException, which stops the actor
                .isNotInstanceOf(TbRuleNodeUpdateException.class);
        verify(systemContext).scheduleMsgWithDelay(selfActor, RuleNodeInitRetryMsg.INSTANCE, 5000L);
        assertNodeInactive(processor);

        processor.onInitRetryMsg(); // the destroyed node instance is not mistaken for a started one
        assertThat(initAttempts.get()).isEqualTo(3);
        assertThat(stateOf(processor)).isEqualTo(ComponentLifecycleState.ACTIVE);
    }

    @Test
    void unrecoverableFailureOnUpdateStillFailsTheUpdate() throws Exception {
        var processor = createProcessor();
        processor.start(null);

        initFailuresLeft.set(1);
        unrecoverableFailure = true;
        when(ruleChainService.findRuleNodeById(TENANT_ID, RULE_NODE_ID)).thenReturn(ruleNodeWithConfig("changed"));
        assertThatThrownBy(() -> processor.onUpdate(null)).isInstanceOf(TbRuleNodeUpdateException.class);
        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
    }

    @Test
    void failedStartKeepsTheActorAliveAndIsRetried() throws Exception {
        NotificationRuleProcessor notificationRuleProcessor = mock(NotificationRuleProcessor.class);
        when(systemContext.getNotificationRuleProcessor()).thenReturn(notificationRuleProcessor);
        initFailuresLeft.set(1);
        var actor = createActor();

        actor.init(selfActor); // does not throw, so the actor system does not stop the actor after its own init retries

        verify(systemContext).scheduleMsgWithDelay(selfActor, RuleNodeInitRetryMsg.INSTANCE, 5000L);
        verify(notificationRuleProcessor).process(any());
        var processor = (RuleNodeActorMessageProcessor) ReflectionTestUtils.getField(actor, "processor");
        assertNodeInactive(processor);

        actor.process(RuleNodeInitRetryMsg.INSTANCE);
        assertThat(initAttempts.get()).isEqualTo(2);
        assertThat(stateOf(processor)).isEqualTo(ComponentLifecycleState.ACTIVE);
        // the recovery is recorded, so the node's events and notification rules don't keep reporting the failed start
        verify(systemContext).persistLifecycleEvent(TENANT_ID, RULE_NODE_ID, ComponentLifecycleEvent.STARTED, null);
        verify(notificationRuleProcessor, times(2)).process(any());
    }

    @Test
    void nodeStartedByPartitionChangeAfterFailedStartRecordsStartedEvent() throws Exception {
        NotificationRuleProcessor notificationRuleProcessor = mock(NotificationRuleProcessor.class);
        when(systemContext.getNotificationRuleProcessor()).thenReturn(notificationRuleProcessor);
        initFailuresLeft.set(1);
        var actor = createActor();
        actor.init(selfActor);

        actor.process(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE));

        assertThat(stateOf((RuleNodeActorMessageProcessor) ReflectionTestUtils.getField(actor, "processor"))).isEqualTo(ComponentLifecycleState.ACTIVE);
        verify(systemContext).persistLifecycleEvent(TENANT_ID, RULE_NODE_ID, ComponentLifecycleEvent.STARTED, null);
        verify(notificationRuleProcessor, times(2)).process(any());

        clearInvocations(systemContext, notificationRuleProcessor);
        actor.process(RuleNodeInitRetryMsg.INSTANCE); // the pending retry finds the node started: nothing more to record
        actor.process(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE));
        verify(systemContext, never()).persistLifecycleEvent(any(), any(), any(), any());
        verify(notificationRuleProcessor, never()).process(any());
    }

    @Test
    void missingNodeClassIsNotRetried() {
        when(ruleChainService.findRuleNodeById(TENANT_ID, RULE_NODE_ID)).thenAnswer(inv -> {
            RuleNode ruleNode = ruleNodeWithConfig("initial");
            ruleNode.setType("org.thingsboard.rule.engine.NoSuchNode");
            return ruleNode;
        });
        var processor = createProcessor();

        assertThatThrownBy(() -> processor.onPartitionChangeMsg(PartitionChangeMsg.forAllTenants(ServiceType.TB_RULE_ENGINE)))
                .isInstanceOf(TbNodeException.class)
                .hasCauseInstanceOf(ClassNotFoundException.class);
        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
    }

    @Test
    void unrecoverableCauseWrappedInAnotherExceptionIsNotRetried() {
        var processor = createProcessor();
        assertThat(processor.scheduleInitRetry(new RuntimeException(new TbNodeException("bad config", true)))).isFalse();
        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
    }

    @Test
    void unrecoverableStartFailureStillFailsActorInit() {
        initFailuresLeft.set(1);
        unrecoverableFailure = true;
        var actor = createActor();

        assertThatThrownBy(() -> actor.init(selfActor)).isInstanceOf(TbActorException.class);
        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
    }

    @Test
    void startFailureFailsActorInitWhenRetryIsDisabled() {
        when(systemContext.isRuleNodeInitRetryEnabled()).thenReturn(false);
        initFailuresLeft.set(1);
        var actor = createActor();

        assertThatThrownBy(() -> actor.init(selfActor)).isInstanceOf(TbActorException.class);
        verify(systemContext, never()).scheduleMsgWithDelay(any(), any(), anyLong());
    }

    private RuleNodeActor createActor() {
        return (RuleNodeActor) new RuleNodeActor.ActorCreator(systemContext, TENANT_ID, new RuleChainId(UUID.randomUUID()),
                "Test Rule Chain", RULE_NODE_ID).createActor();
    }

    private static RuleNode ruleNodeWithConfig(String value) {
        RuleNode ruleNode = new RuleNode(RULE_NODE_ID);
        ruleNode.setName("MQTT publisher");
        ruleNode.setType(FlakyInitNode.class.getName());
        ruleNode.setConfiguration(JacksonUtil.newObjectNode().put("value", value));
        ruleNode.setSingletonMode(false);
        return ruleNode;
    }

    private RuleNodeActorMessageProcessor createProcessor() {
        return new RuleNodeActorMessageProcessor(TENANT_ID, "Test Rule Chain", RULE_NODE_ID, systemContext, selfActor);
    }

    private static void assertNodeInactive(RuleNodeActorMessageProcessor processor) {
        assertThat(stateOf(processor)).isNotEqualTo(ComponentLifecycleState.ACTIVE);
    }

    private static ComponentLifecycleState stateOf(RuleNodeActorMessageProcessor processor) {
        return (ComponentLifecycleState) ReflectionTestUtils.getField(processor, "state");
    }

    public static class FlakyInitNode implements TbNode {

        @Override
        public void init(TbContext ctx, TbNodeConfiguration configuration) throws TbNodeException {
            initAttempts.incrementAndGet();
            if (initFailuresLeft.getAndUpdate(v -> Math.max(0, v - 1)) > 0) {
                throw new TbNodeException("CLUSTERDOWN The cluster is down", unrecoverableFailure);
            }
        }

        @Override
        public void onMsg(TbContext ctx, TbMsg msg) {
        }
    }

}
