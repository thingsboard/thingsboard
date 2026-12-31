// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.actors.ruleChain;

import lombok.extern.slf4j.Slf4j;
import org.thingsboard.server.actors.ActorSystemContext;
import org.thingsboard.server.actors.TbActor;
import org.thingsboard.server.actors.TbActorCtx;
import org.thingsboard.server.actors.TbActorException;
import org.thingsboard.server.actors.TbActorId;
import org.thingsboard.server.actors.TbEntityActorId;
import org.thingsboard.server.actors.service.ContextBasedCreator;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.RuleNodeId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.plugin.ComponentLifecycleEvent;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.common.msg.TbActorMsg;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.plugin.ComponentLifecycleMsg;
import org.thingsboard.server.common.msg.queue.PartitionChangeMsg;

@Slf4j
public class RuleNodeActor extends RuleEngineComponentActor<RuleNodeId, RuleNodeActorMessageProcessor> {

    private final String ruleChainName;
    private final RuleChainId ruleChainId;
    private final RuleNodeId ruleNodeId;
    // Rule node already loaded by the parent rule chain actor; null means the processor reads it from the database
    private RuleNode preloadedRuleNode;
    private int failedStarts;

    private RuleNodeActor(ActorSystemContext systemContext, TenantId tenantId,
                          RuleChainId ruleChainId, String ruleChainName, RuleNodeId ruleNodeId, RuleNode preloadedRuleNode) {
        super(systemContext, tenantId, ruleNodeId);
        this.ruleChainName = ruleChainName;
        this.ruleChainId = ruleChainId;
        this.ruleNodeId = ruleNodeId;
        this.preloadedRuleNode = preloadedRuleNode;
    }

    @Override
    protected RuleNodeActorMessageProcessor createProcessor(TbActorCtx ctx) {
        RuleNode ruleNode = preloadedRuleNode;
        // Use the preloaded node for the first init only: init retries and re-inits after a failed start
        // must read the current rule node, which the user may have fixed in the meantime
        preloadedRuleNode = null;
        return new RuleNodeActorMessageProcessor(tenantId, this.ruleChainName, ruleNodeId, systemContext, ctx, ruleNode);
    }

    @Override
    protected void initProcessor(TbActorCtx ctx) throws TbActorException {
        try {
            super.initProcessor(ctx);
        } catch (TbActorException e) {
            failedStarts++;
            // The first attempts are left to the actor system: the actor is not ready yet, so messages routed to the
            // node wait in its mailbox instead of failing (a skipping queue would drop them), and a short outage passes
            // without a notification. The actor system stops the actor after its last attempt, and the node would stay
            // down until the rule chain is saved again, so for a recoverable failure (e.g. cache, DB or DNS outage) the
            // actor then stays alive with the node inactive, and the node itself retries its initialization with backoff.
            if (failedStarts >= handOverToNodeAttempt() && processor != null
                    && e.getCause() instanceof Exception cause && processor.scheduleInitRetry(cause)) {
                processNotificationRule(ComponentLifecycleEvent.STARTED, cause);
                if (systemContext.isStatisticsEnabled()) {
                    scheduleStatsPersistTick();
                }
                return;
            }
            throw e;
        }
    }

    private int handOverToNodeAttempt() {
        int handOverAttempt = Math.max(1, systemContext.getRuleNodeHandOverAttempt());
        int actorSystemAttempts = systemContext.getMaxActorInitAttempts();
        // the node must take over by the actor system's last attempt, or the actor is stopped first
        return actorSystemAttempts > 0 ? Math.min(handOverAttempt, actorSystemAttempts) : handOverAttempt;
    }

    @Override
    protected boolean doProcess(TbActorMsg msg) {
        switch (msg.getMsgType()) {
            case COMPONENT_LIFE_CYCLE_MSG:
            case RULE_NODE_UPDATED_MSG:
                onComponentLifecycleMsg((ComponentLifecycleMsg) msg);
                break;
            case RULE_CHAIN_TO_RULE_MSG:
                onRuleChainToRuleNodeMsg((RuleChainToRuleNodeMsg) msg);
                break;
            case RULE_TO_SELF_MSG:
                onRuleNodeToSelfMsg((RuleNodeToSelfMsg) msg);
                break;
            case STATS_PERSIST_TICK_MSG:
                onStatsPersistTick(id);
                break;
            case PARTITION_CHANGE_MSG:
                onClusterEventMsg((PartitionChangeMsg) msg);
                break;
            case RULE_NODE_INIT_RETRY_MSG:
                onInitRetryMsg();
                break;
            default:
                return false;
        }
        return true;
    }

    private void onInitRetryMsg() {
        boolean recovering = processor.isInitRetryPending();
        try {
            processor.onInitRetryMsg();
        } catch (Exception e) {
            logAndPersist("onInitRetry", e);
        }
        logStartedIfRecovered(recovering);
    }

    @Override
    protected void onClusterEventMsg(PartitionChangeMsg msg) {
        boolean recovering = processor.isInitRetryPending();
        super.onClusterEventMsg(msg);
        logStartedIfRecovered(recovering);
    }

    // The failed start or update was recorded as a lifecycle event and notification; record the recovery too,
    // so the node's events and lifecycle notification rules don't keep reporting a node that is running as failed.
    private void logStartedIfRecovered(boolean recovering) {
        if (recovering && processor.isNodeStarted()) {
            logLifecycleEvent(ComponentLifecycleEvent.STARTED, null);
        }
    }

    private void onRuleNodeToSelfMsg(RuleNodeToSelfMsg msg) {
        if (log.isDebugEnabled()) {
            log.debug("[{}][{}][{}] Going to process rule msg: {}", ruleChainId, id, processor.getComponentName(), msg.getMsg());
        }
        try {
            processor.onRuleToSelfMsg(msg);
            increaseMessagesProcessedCount();
        } catch (Exception e) {
            logAndPersist("onRuleMsg", e);
        }
    }

    private void onRuleChainToRuleNodeMsg(RuleChainToRuleNodeMsg envelope) {
        TbMsg msg = envelope.getMsg();
        if (!msg.isValid()) {
            if (log.isTraceEnabled()) {
                log.trace("Skip processing of message: {} because it is no longer valid!", msg);
            }
            return;
        }
        if (log.isDebugEnabled()) {
            log.debug("[{}][{}][{}] Going to process rule engine msg: {}", ruleChainId, id, processor.getComponentName(), msg);
        }
        try {
            processor.onRuleChainToRuleNodeMsg(envelope);
            increaseMessagesProcessedCount();
        } catch (Exception e) {
            logAndPersist("onRuleMsg", e);
        }
    }

    public static class ActorCreator extends ContextBasedCreator {

        private final TenantId tenantId;
        private final RuleChainId ruleChainId;
        private final String ruleChainName;
        private final RuleNodeId ruleNodeId;
        private final RuleNode ruleNode;

        public ActorCreator(ActorSystemContext context, TenantId tenantId, RuleChainId ruleChainId, String ruleChainName, RuleNodeId ruleNodeId) {
            this(context, tenantId, ruleChainId, ruleChainName, ruleNodeId, null);
        }

        public ActorCreator(ActorSystemContext context, TenantId tenantId, RuleChainId ruleChainId, String ruleChainName, RuleNodeId ruleNodeId, RuleNode ruleNode) {
            super(context);
            this.tenantId = tenantId;
            this.ruleChainId = ruleChainId;
            this.ruleChainName = ruleChainName;
            this.ruleNodeId = ruleNodeId;
            this.ruleNode = ruleNode;
        }

        @Override
        public TbActorId createActorId() {
            return new TbEntityActorId(ruleNodeId);
        }

        @Override
        public TbActor createActor() {
            return new RuleNodeActor(context, tenantId, ruleChainId, ruleChainName, ruleNodeId, ruleNode);
        }
    }

    @Override
    protected RuleChainId getRuleChainId() {
        return ruleChainId;
    }

    @Override
    protected String getRuleChainName() {
        return ruleChainName;
    }

    @Override
    protected long getErrorPersistFrequency() {
        return systemContext.getRuleNodeErrorPersistFrequency();
    }

}
