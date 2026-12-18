// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.actors.ruleChain;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.thingsboard.common.util.DebugModeUtil;
import org.thingsboard.common.util.RecoveryAware;
import org.thingsboard.rule.engine.api.TbNode;
import org.thingsboard.rule.engine.api.TbNodeConfiguration;
import org.thingsboard.rule.engine.api.TbNodeException;
import org.thingsboard.server.actors.ActorSystemContext;
import org.thingsboard.server.actors.TbActorCtx;
import org.thingsboard.server.actors.TbRuleNodeUpdateException;
import org.thingsboard.server.actors.shared.ComponentMsgProcessor;
import org.thingsboard.server.common.data.ApiUsageRecordKey;
import org.thingsboard.server.common.data.id.RuleNodeId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.plugin.ComponentLifecycleState;
import org.thingsboard.server.common.data.rule.RuleNode;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.queue.PartitionChangeMsg;
import org.thingsboard.server.common.msg.queue.RuleNodeException;
import org.thingsboard.server.common.msg.queue.RuleNodeInfo;
import org.thingsboard.server.common.msg.queue.ServiceType;
import org.thingsboard.server.common.msg.queue.TopicPartitionInfo;
import org.thingsboard.server.common.stats.TbApiUsageReportClient;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.service.component.ComponentDiscoveryService;

/**
 * @author Andrew Shvayka
 */
@Slf4j
public class RuleNodeActorMessageProcessor extends ComponentMsgProcessor<RuleNodeId> {

    private static final String UNKNOWN_NAME = "Unknown";
    private final String ruleChainName;
    private final TbApiUsageReportClient apiUsageClient;
    private final DefaultTbContext defaultCtx;
    private final ComponentDiscoveryService componentService;
    private TbNode tbNode;
    private RuleNodeInfo info;
    private final TbActorCtx selfActor;
    private int initRetryAttempt;
    private boolean initRetryScheduled;
    // Whether ${secret:...} placeholders in self's configuration are already replaced by the secret values
    private boolean selfSecretsResolved;

    RuleNodeActorMessageProcessor(TenantId tenantId, String ruleChainName,
                                  RuleNodeId ruleNodeId, ActorSystemContext systemContext, TbActorCtx selfActor) {
        this(tenantId, ruleChainName, ruleNodeId, systemContext, selfActor, null);
    }

    RuleNodeActorMessageProcessor(TenantId tenantId, String ruleChainName,
                                  RuleNodeId ruleNodeId, ActorSystemContext systemContext, TbActorCtx selfActor, RuleNode preloadedRuleNode) {
        super(systemContext, tenantId, ruleNodeId);
        this.selfActor = selfActor;
        this.apiUsageClient = systemContext.getApiUsageClient();
        this.ruleChainName = ruleChainName;
        this.componentService = systemContext.getComponentService();
        // The parent rule chain actor has just loaded this node; reuse it instead of another round trip to the database.
        RuleNode ruleNode = preloadedRuleNode != null && ruleNodeId.equals(preloadedRuleNode.getId()) ?
                copyOf(preloadedRuleNode) : systemContext.getRuleChainService().findRuleNodeById(tenantId, entityId);
        this.info = new RuleNodeInfo(ruleNodeId, ruleChainName, getName(ruleNode));
        // Secrets are resolved in start(): resolving them reads the cache, and a failure here would happen
        // before the processor exists, out of reach of the init retry
        this.defaultCtx = new DefaultTbContext(systemContext, ruleChainName, new RuleNodeCtx(tenantId, selfActor, ruleNode));
    }

    @Override
    public void start(TbActorCtx context) throws Exception {
        if (isMyNodePartition()) {
            log.debug("[{}][{}] Starting", tenantId, entityId);
            resolveSelfSecrets();
            tbNode = initComponent(defaultCtx.getSelf());
            if (tbNode != null) {
                state = ComponentLifecycleState.ACTIVE;
                initRetryAttempt = 0;
            }
        }
    }

    @Override
    public void onUpdate(TbActorCtx context) throws Exception {
        RuleNode newRuleNode = systemContext.getRuleChainService().findRuleNodeById(tenantId, entityId);
        if (isMyNodePartition(newRuleNode)) {
            this.info = new RuleNodeInfo(entityId, ruleChainName, getName(newRuleNode));
            boolean secretsResolved = resolveSecretsOnUpdate(newRuleNode);
            // the configurations are compared with their secrets resolved, so a changed secret value restarts the node
            boolean restartRequired = !secretsResolved || state != ComponentLifecycleState.ACTIVE ||
                    !(defaultCtx.getSelf().getType().equals(newRuleNode.getType()) &&
                            defaultCtx.getSelf().getConfiguration().equals(newRuleNode.getConfiguration()));
            updateSelf(newRuleNode, secretsResolved);
            if (restartRequired) {
                if (tbNode != null) {
                    stop(context);
                    tbNode = null;
                }
                try {
                    start(context);
                } catch (Exception e) {
                    if (scheduleInitRetry(e)) {
                        // keep the actor with the node inactive: the retry starts the node once the cause is gone
                        throw e;
                    }
                    throw new TbRuleNodeUpdateException("Failed to update rule node", e);
                }
            }
        } else {
            // Self is updated on a server that doesn't own the node too: a pending init retry or a later partition
            // change decides from self whether this server runs the node, and must not start it from a stale config
            // (e.g. a node that was just switched to singleton mode).
            updateSelf(newRuleNode, false);
            if (tbNode != null) {
                stop(null);
                tbNode = null;
            }
        }
    }

    // Returns false if the secrets could not be resolved now and the update goes on with them unresolved: start()
    // resolves them again, and a failure there is retried like any other failed initialization.
    private boolean resolveSecretsOnUpdate(RuleNode ruleNode) {
        try {
            ruleNode.setConfiguration(resolveSecrets(ruleNode));
            return true;
        } catch (RuntimeException e) {
            if (!systemContext.isRuleNodeInitRetryEnabled() || RecoveryAware.isUnrecoverable(e)) {
                // previous behavior: the update fails, and a running node keeps its current configuration
                throw e;
            }
            log.debug("[{}][{}] Failed to resolve secrets on update, the node is restarted once they resolve: {}", tenantId, entityId, e.getMessage());
            return false;
        }
    }

    private void updateSelf(RuleNode ruleNode, boolean secretsResolved) {
        defaultCtx.updateSelf(ruleNode);
        selfSecretsResolved = secretsResolved;
    }

    @Override
    public void stop(TbActorCtx context) {
        log.debug("[{}][{}] Stopping", tenantId, entityId);
        if (tbNode != null) {
            tbNode.destroy();
            state = ComponentLifecycleState.SUSPENDED;
        }
    }

    @Override
    public void onPartitionChangeMsg(PartitionChangeMsg msg) throws Exception {
        log.debug("[{}][{}] onPartitionChangeMsg: [{}]", tenantId, entityId, msg);
        if (tbNode != null) {
            if (!isMyNodePartition()) {
                stop(null);
                tbNode = null;
            } else {
                tbNode.onPartitionChangeMsg(defaultCtx, msg);
            }
        } else if (isMyNodePartition()) {
            startOrScheduleInitRetry();
        }
    }

    // A rule node that failed to initialize (on actor start, rule node update or partition change, e.g. while
    // cache/DB/DNS was unavailable) used to stay inactive until the rule chain was saved again; now its
    // initialization is retried with backoff.
    void onInitRetryMsg() throws Exception {
        initRetryScheduled = false;
        if (tbNode != null || !isMyNodePartition()) {
            log.debug("[{}][{}] Skipping init retry: node is already started or does not belong to this partition", tenantId, entityId);
            initRetryAttempt = 0;
            return;
        }
        log.info("[{}][{}][{}] Retrying rule node initialization, attempt {}", tenantId, entityId, getComponentName(), initRetryAttempt);
        startOrScheduleInitRetry();
        if (tbNode != null) {
            log.info("[{}][{}][{}] Rule node initialized after retry", tenantId, entityId, getComponentName());
        }
    }

    private void startOrScheduleInitRetry() throws Exception {
        try {
            start(null);
        } catch (Exception e) {
            scheduleInitRetry(e);
            throw e;
        }
    }

    // Returns true if an init retry is pending after this failure, false if the failure will not be retried
    boolean scheduleInitRetry(Exception e) {
        if (!systemContext.isRuleNodeInitRetryEnabled() || RecoveryAware.isUnrecoverable(e)) {
            return false;
        }
        if (initRetryScheduled) {
            return true;
        }
        long initialDelay = Math.max(1, systemContext.getRuleNodeInitRetryInitialDelayMs());
        long maxDelay = Math.max(initialDelay, systemContext.getRuleNodeInitRetryMaxDelayMs());
        long delay = Math.min(maxDelay, initialDelay << Math.min(initRetryAttempt, 20));
        initRetryAttempt++;
        initRetryScheduled = true;
        log.warn("[{}][{}][{}] Failed to initialize rule node, retry #{} in {} ms. Cause: {}",
                tenantId, entityId, getComponentName(), initRetryAttempt, delay, e.getMessage());
        scheduleMsgWithDelay(selfActor, RuleNodeInitRetryMsg.INSTANCE, delay);
        return true;
    }

    // True while the node is down after a failed initialization that is going to be (or is being) retried
    boolean isInitRetryPending() {
        return initRetryAttempt > 0;
    }

    boolean isNodeStarted() {
        return tbNode != null;
    }

    public void onRuleToSelfMsg(RuleNodeToSelfMsg msg) throws Exception {
        checkComponentStateActive(msg.getMsg());
        TbMsg tbMsg = msg.getMsg();
        int ruleNodeCount = tbMsg.getAndIncrementRuleNodeCounter();
        var tenantProfileConfiguration = getTenantProfileConfiguration();
        int maxRuleNodeExecutionsPerMessage = tenantProfileConfiguration.getMaxRuleNodeExecsPerMessage();
        if (maxRuleNodeExecutionsPerMessage == 0 || ruleNodeCount < maxRuleNodeExecutionsPerMessage) {
            apiUsageClient.report(tenantId, tbMsg.getCustomerId(), ApiUsageRecordKey.RE_EXEC_COUNT);
            persistDebugInputIfAllowed(msg.getMsg(), "Self");
            try {
                tbNode.onMsg(defaultCtx, msg.getMsg());
            } catch (Exception e) {
                defaultCtx.tellFailure(msg.getMsg(), e);
            }
        } else {
            tbMsg.getCallback().onFailure(new RuleNodeException("Message is processed by more than " + maxRuleNodeExecutionsPerMessage + " rule nodes!", ruleChainName, defaultCtx.getSelf()));
        }
    }

    void onRuleChainToRuleNodeMsg(RuleChainToRuleNodeMsg msg) throws Exception {
        if (!isMyNodePartition()) {
            putToNodePartition(msg.getMsg());
        } else {
            msg.getMsg().getCallback().onProcessingStart(info);
            checkComponentStateActive(msg.getMsg());
            TbMsg tbMsg = msg.getMsg();
            int ruleNodeCount = tbMsg.getAndIncrementRuleNodeCounter();
            var tenantProfileConfiguration = getTenantProfileConfiguration();
            int maxRuleNodeExecutionsPerMessage = tenantProfileConfiguration.getMaxRuleNodeExecsPerMessage();
            if (maxRuleNodeExecutionsPerMessage == 0 || ruleNodeCount < maxRuleNodeExecutionsPerMessage) {
                apiUsageClient.report(tenantId, tbMsg.getCustomerId(), ApiUsageRecordKey.RE_EXEC_COUNT);
                persistDebugInputIfAllowed(msg.getMsg(), msg.getFromRelationType());
                try {
                    tbNode.onMsg(msg.getCtx(), msg.getMsg());
                } catch (Exception e) {
                    msg.getCtx().tellFailure(msg.getMsg(), e);
                }
            } else {
                tbMsg.getCallback().onFailure(new RuleNodeException("Message is processed by more than " + maxRuleNodeExecutionsPerMessage + " rule nodes!", ruleChainName, defaultCtx.getSelf()));
            }
        }
    }

    @Override
    public String getComponentName() {
        return getName(defaultCtx.getSelf());
    }

    private String getName(RuleNode ruleNode) {
        return ruleNode != null ? ruleNode.getName() : UNKNOWN_NAME;
    }

    private TbNode initComponent(RuleNode ruleNode) throws Exception {
        TbNode tbNode = null;
        if (ruleNode != null) {
            try {
                Class<?> componentClazz = Class.forName(ruleNode.getType());
                tbNode = (TbNode) (componentClazz.getDeclaredConstructor().newInstance());
            } catch (ReflectiveOperationException e) {
                // a missing or non-instantiable node class won't appear on a retry
                throw new TbNodeException(e, true);
            }
            tbNode.init(defaultCtx, new TbNodeConfiguration(ruleNode.getConfiguration()));
        }
        return tbNode;
    }

    @Override
    protected RuleNodeException getInactiveException() {
        return new RuleNodeException("Rule Node is not active! Failed to initialize.", ruleChainName, defaultCtx.getSelf());
    }

    private boolean isMyNodePartition() {
        return isMyNodePartition(defaultCtx.getSelf());
    }

    private boolean isMyNodePartition(RuleNode ruleNode) {
        boolean result = ruleNode == null || !ruleNode.isSingletonMode()
                || systemContext.getDiscoveryService().isMonolith()
                || defaultCtx.isLocalEntity(ruleNode.getId());
        if (!result) {
            log.trace("[{}][{}] Is not my node partition", tenantId, entityId);
        }
        return result;
    }

    //Message will return after processing. See RuleChainActorMessageProcessor.pushToTarget.
    private void putToNodePartition(TbMsg source) {
        TbMsg tbMsg = TbMsg.newMsg(source, source.getQueueName(), source.getRuleChainId(), entityId);
        TopicPartitionInfo tpi = systemContext.resolve(ServiceType.TB_RULE_ENGINE, tbMsg.getQueueName(), tenantId, defaultCtx.getSelf().getId());
        TransportProtos.ToRuleEngineMsg toQueueMsg = TransportProtos.ToRuleEngineMsg.newBuilder()
                .setTenantIdMSB(tenantId.getId().getMostSignificantBits())
                .setTenantIdLSB(tenantId.getId().getLeastSignificantBits())
                .setTbMsgProto(TbMsg.toProto(tbMsg))
                .build();
        systemContext.getClusterService().pushMsgToRuleEngine(tpi, tbMsg.getId(), toQueueMsg, null);
        defaultCtx.ack(source);
    }

    private void persistDebugInputIfAllowed(TbMsg msg, String fromNodeConnectionType) {
        if (DebugModeUtil.isDebugAllAvailable(defaultCtx.getSelf())) {
            systemContext.persistDebugInput(tenantId, entityId, msg, fromNodeConnectionType);
        }
    }

    // The RuleNode copy constructor shares the configuration JSON, so it is deep-copied to keep the parent rule chain's
    // instance untouched by anything done to this node's configuration. The copy constructor also
    // skips queueName, configurationVersion and debugMode, which are set explicitly to match a node read from the database.
    @SuppressWarnings("deprecation")
    static RuleNode copyOf(RuleNode ruleNode) {
        RuleNode copy = new RuleNode(ruleNode);
        copy.setQueueName(ruleNode.getQueueName());
        copy.setConfigurationVersion(ruleNode.getConfigurationVersion());
        copy.setDebugMode(ruleNode.isDebugMode());
        if (ruleNode.getConfiguration() != null) {
            copy.setConfiguration(ruleNode.getConfiguration().deepCopy());
        }
        return copy;
    }

    private void resolveSelfSecrets() {
        RuleNode self = defaultCtx.getSelf();
        if (!selfSecretsResolved && self != null) {
            self.setConfiguration(resolveSecrets(self));
            selfSecretsResolved = true;
        }
    }

    // Resolves the secrets in a copy of the configuration, so a failure halfway (e.g. the cache is down) leaves the
    // node's configuration with all of its placeholders for the next attempt
    private JsonNode resolveSecrets(RuleNode ruleNode) {
        JsonNode configuration = ruleNode.getConfiguration();
        if (configuration == null || !componentService.getRuleNodeInfo(ruleNode.getType()).map(info -> info.getAnnotation().hasSecrets()).orElse(false)) {
            return configuration;
        }
        JsonNode resolved = configuration.deepCopy();
        systemContext.getSecretConfigurationService().replaceSecretUsages(tenantId, resolved);
        return resolved;
    }

}
