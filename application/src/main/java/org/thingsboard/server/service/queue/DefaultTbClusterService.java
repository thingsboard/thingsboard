// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.queue;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.checkerframework.checker.nullness.qual.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.common.util.SetCache;
import org.thingsboard.integration.api.data.IntegrationDownlinkMsg;
import org.thingsboard.server.cache.TbTransactionalCache;
import org.thingsboard.server.cluster.TbClusterService;
import org.thingsboard.server.common.data.ApiUsageState;
import org.thingsboard.server.common.data.Customer;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.EdgeUtils;
import org.thingsboard.server.common.data.EntityType;
import org.thingsboard.server.common.data.HasName;
import org.thingsboard.server.common.data.HasRuleEngineProfile;
import org.thingsboard.server.common.data.ResourceType;
import org.thingsboard.server.common.data.TbResourceInfo;
import org.thingsboard.server.common.data.Tenant;
import org.thingsboard.server.common.data.TenantProfile;
import org.thingsboard.server.common.data.User;
import org.thingsboard.server.common.data.agent.AgentAppEvent;
import org.thingsboard.server.common.data.agent.ProcessingStartStatus;
import org.thingsboard.server.common.data.agent.AgentAppUnitInfo;
import org.thingsboard.server.common.data.agent.AgentBulkAction;
import org.thingsboard.server.common.data.agent.BulkOperationRequest;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.cf.CalculatedField;
import org.thingsboard.server.common.data.edge.EdgeEventActionType;
import org.thingsboard.server.common.data.edge.EdgeEventType;
import org.thingsboard.server.common.data.id.AgentId;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.id.AssetProfileId;
import org.thingsboard.server.common.data.id.CustomerId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.DeviceProfileId;
import org.thingsboard.server.common.data.id.EdgeId;
import org.thingsboard.server.common.data.id.EntityGroupId;
import org.thingsboard.server.common.data.id.EntityId;
import org.thingsboard.server.common.data.id.RuleChainId;
import org.thingsboard.server.common.data.id.TbResourceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.id.UserId;
import org.thingsboard.server.common.data.msg.TbMsgType;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.plugin.ComponentLifecycleEvent;
import org.thingsboard.server.common.data.queue.Queue;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.ToDeviceActorNotificationMsg;
import org.thingsboard.server.common.msg.edge.EdgeEventUpdateMsg;
import org.thingsboard.server.common.msg.edge.EdgeHighPriorityMsg;
import org.thingsboard.server.common.msg.edge.FromEdgeSyncResponse;
import org.thingsboard.server.common.msg.edge.ToEdgeSyncRequest;
import org.thingsboard.server.common.msg.plugin.ComponentLifecycleMsg;
import org.thingsboard.server.common.msg.queue.ServiceType;
import org.thingsboard.server.common.msg.queue.TopicPartitionInfo;
import org.thingsboard.server.common.msg.rpc.FromDeviceRpcResponse;
import org.thingsboard.server.common.msg.rule.engine.DeviceEdgeUpdateMsg;
import org.thingsboard.server.common.msg.rule.engine.DeviceNameOrTypeUpdateMsg;
import org.thingsboard.server.common.util.ProtoUtils;
import org.thingsboard.server.dao.edge.EdgeService;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.gen.integration.ToIntegrationExecutorNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.gen.transport.TransportProtos.AgentAppEventNotificationProto;
import org.thingsboard.server.gen.transport.TransportProtos.LogStreamRequestProto;
import org.thingsboard.server.gen.transport.TransportProtos.ComponentLifecycleMsgProto;
import org.thingsboard.server.gen.transport.TransportProtos.DeviceStateServiceMsgProto;
import org.thingsboard.server.gen.transport.TransportProtos.EdgeNotificationMsgProto;
import org.thingsboard.server.gen.transport.TransportProtos.EntityDeleteMsg;
import org.thingsboard.server.gen.transport.TransportProtos.FromDeviceRPCResponseProto;
import org.thingsboard.server.gen.transport.TransportProtos.IntegrationDownlinkMsgProto;
import org.thingsboard.server.gen.transport.TransportProtos.QueueDeleteMsg;
import org.thingsboard.server.gen.transport.TransportProtos.QueueUpdateMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ResourceDeleteMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ResourceUpdateMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToAgentNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToCalculatedFieldMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToCalculatedFieldNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToCoreMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToCoreNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToEdgeMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToEdgeNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToRuleEngineMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToRuleEngineNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToTbReportNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToTransportMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToVersionControlServiceMsg;
import org.thingsboard.server.gen.transport.TransportProtos.X509CertificateRevokedMsg;
import org.thingsboard.server.queue.TbQueueCallback;
import org.thingsboard.server.queue.TbQueueProducer;
import org.thingsboard.server.queue.common.MultipleTbQueueCallbackWrapper;
import org.thingsboard.server.queue.common.TbProtoQueueMsg;
import org.thingsboard.server.queue.common.TbRuleEngineProducerService;
import org.thingsboard.server.queue.discovery.PartitionService;
import org.thingsboard.server.queue.discovery.TopicService;
import org.thingsboard.server.queue.discovery.event.ServiceListChangedEvent;
import org.thingsboard.server.queue.provider.TbQueueProducerProvider;
import org.thingsboard.server.service.executors.DbCallbackExecutorService;
import org.thingsboard.server.service.gateway_device.GatewayNotificationsService;
import org.thingsboard.server.dao.ota.OtaPackageStateService;
import org.thingsboard.server.service.profile.TbAssetProfileCache;
import org.thingsboard.server.service.profile.TbDeviceProfileCache;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.thingsboard.server.common.util.ProtoUtils.toProto;

@Service
@Slf4j
@RequiredArgsConstructor
public class DefaultTbClusterService implements TbClusterService {

    @Value("${cluster.stats.enabled:false}")
    private boolean statsEnabled;
    @Value("${edges.enabled:true}")
    protected boolean edgesEnabled;

    private final AtomicInteger toCoreMsgs = new AtomicInteger(0);
    private final AtomicInteger toCoreNfs = new AtomicInteger(0);
    private final AtomicInteger toIntegrationExecutorNfs = new AtomicInteger(0);
    private final AtomicInteger toRuleEngineMsgs = new AtomicInteger(0);
    private final AtomicInteger toRuleEngineNfs = new AtomicInteger(0);
    private final AtomicInteger toTransportNfs = new AtomicInteger(0);
    private final AtomicInteger toEdgeMsgs = new AtomicInteger(0);
    private final AtomicInteger toEdgeNfs = new AtomicInteger(0);
    private final AtomicInteger skippedUnknownServiceNfs = new AtomicInteger(0);

    private static final int RECENTLY_SEEN_SERVICES_MAX_SIZE = 1024;
    // serviceType:serviceId -> seen. Bounded LRU of cluster members ever observed, used to grace a service id that is
    // briefly missing from the live snapshot (see isUnknownService). Fed from ServiceListChangedEvent.
    private final SetCache<String> recentlySeenServices = SetCache.boundedBySize(RECENTLY_SEEN_SERVICES_MAX_SIZE);

    @Autowired
    private PartitionService partitionService;

    @Autowired
    private TbQueueProducerProvider producerProvider;

    @Autowired
    private TbRuleEngineProducerService ruleEngineProducerService;

    @Autowired
    @Lazy
    private OtaPackageStateService otaPackageStateService;

    private final TopicService topicService;
    private final TbDeviceProfileCache deviceProfileCache;
    private final TbAssetProfileCache assetProfileCache;
    private final GatewayNotificationsService gatewayNotificationsService;
    private final EntityGroupService entityGroupService;
    private final EdgeService edgeService;
    private final TbTransactionalCache<EdgeId, String> edgeIdServiceIdCache;
    private final DbCallbackExecutorService dbCallbackExecutor;
    private final TbTransactionalCache<AgentId, String> agentIdServiceIdCache;

    @Override
    public void pushMsgToCore(TenantId tenantId, EntityId entityId, ToCoreMsg msg, TbQueueCallback callback) {
        TopicPartitionInfo tpi = partitionService.resolve(ServiceType.TB_CORE, tenantId, entityId);
        producerProvider.getTbCoreMsgProducer().send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), msg), callback);
        toCoreMsgs.incrementAndGet();
    }

    @Override
    public void pushMsgToCore(TopicPartitionInfo tpi, UUID msgId, ToCoreMsg msg, TbQueueCallback callback) {
        producerProvider.getTbCoreMsgProducer().send(tpi, new TbProtoQueueMsg<>(msgId, msg), callback);
        toCoreMsgs.incrementAndGet();
    }

    @Override
    public void pushMsgToCore(ToDeviceActorNotificationMsg msg, TbQueueCallback callback) {
        TopicPartitionInfo tpi = partitionService.resolve(ServiceType.TB_CORE, msg.getTenantId(), msg.getDeviceId());
        log.trace("PUSHING msg: {} to:{}", msg, tpi);
        ToCoreMsg toCoreMsg = ToCoreMsg.newBuilder().setToDeviceActorNotification(toProto(msg)).build();
        producerProvider.getTbCoreMsgProducer().send(tpi, new TbProtoQueueMsg<>(msg.getDeviceId().getId(), toCoreMsg), callback);
        toCoreMsgs.incrementAndGet();
    }

    @Override
    public void broadcastToCore(ToCoreNotificationMsg toCoreMsg) {
        UUID msgId = UUID.randomUUID();
        TbQueueProducer<TbProtoQueueMsg<ToCoreNotificationMsg>> toCoreNfProducer = producerProvider.getTbCoreNotificationsMsgProducer();
        Set<String> tbCoreServices = partitionService.getAllServiceIds(ServiceType.TB_CORE);
        for (String serviceId : tbCoreServices) {
            TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_CORE, serviceId);
            toCoreNfProducer.send(tpi, new TbProtoQueueMsg<>(msgId, toCoreMsg), null);
            toCoreNfs.incrementAndGet();
        }
    }

    @Override
    public void broadcastToRuleEngine(ToRuleEngineNotificationMsg toRuleEngineMsg) {
        UUID msgId = UUID.randomUUID();
        TbQueueProducer<TbProtoQueueMsg<ToRuleEngineNotificationMsg>> toRuleEngineNfProducer =
                producerProvider.getRuleEngineNotificationsMsgProducer();
        // Unlike broadcast(ComponentLifecycleMsg), the core service ids are not subtracted: a monolith is one
        // process running both consumers, and the second arrival loses the reconvergence tryLock without doing
        // any work. Subtracting would instead make a rule-engine-only signal skip monolith nodes entirely.
        Set<String> tbRuleEngineServices = partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE);
        for (String serviceId : tbRuleEngineServices) {
            TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, serviceId);
            toRuleEngineNfProducer.send(tpi, new TbProtoQueueMsg<>(msgId, toRuleEngineMsg), null);
            toRuleEngineNfs.incrementAndGet();
        }
    }

    @Override
    public void broadcastToCalculatedFields(ToCalculatedFieldNotificationMsg toCfMsg, TbQueueCallback callback) {
        UUID msgId = UUID.randomUUID();
        TbQueueProducer<TbProtoQueueMsg<ToCalculatedFieldNotificationMsg>> toCfProducer = producerProvider.getCalculatedFieldsNotificationsMsgProducer();
        Set<String> tbReServices = partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE);
        MultipleTbQueueCallbackWrapper callbackWrapper = new MultipleTbQueueCallbackWrapper(tbReServices.size(), callback);
        for (String serviceId : tbReServices) {
            TopicPartitionInfo tpi = topicService.getCalculatedFieldNotificationsTopic(serviceId);
            toCfProducer.send(tpi, new TbProtoQueueMsg<>(msgId, toCfMsg), callbackWrapper);
            toRuleEngineNfs.incrementAndGet();
        }
    }

    @Override
    public void pushMsgToVersionControl(TenantId tenantId, ToVersionControlServiceMsg msg, TbQueueCallback callback) {
        TopicPartitionInfo tpi = partitionService.resolve(ServiceType.TB_VC_EXECUTOR, TenantId.SYS_TENANT_ID, tenantId);
        log.trace("PUSHING msg: {} to:{}", msg, tpi);
        producerProvider.getTbVersionControlMsgProducer().send(tpi, new TbProtoQueueMsg<>(tenantId.getId(), msg), callback);
        toCoreMsgs.incrementAndGet();
    }

    @Override
    public void pushNotificationToCore(String serviceId, IntegrationDownlinkMsg downlink, TbQueueCallback callback) {
        TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_CORE, serviceId);
        IntegrationDownlinkMsgProto.Builder builder = IntegrationDownlinkMsgProto.newBuilder()
                .setTenantIdMSB(downlink.getTenantId().getId().getMostSignificantBits())
                .setTenantIdLSB(downlink.getTenantId().getId().getLeastSignificantBits())
                .setIntegrationIdMSB(downlink.getIntegrationId().getId().getMostSignificantBits())
                .setIntegrationIdLSB(downlink.getIntegrationId().getId().getLeastSignificantBits())
                .setDataProto(TbMsg.toProto(downlink.getTbMsg()));
        ToCoreNotificationMsg msg = ToCoreNotificationMsg.newBuilder().setIntegrationDownlinkMsg(builder).build();
        producerProvider.getTbCoreNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(downlink.getTbMsg().getId(), msg), callback);
        toCoreNfs.incrementAndGet();
    }

    @Override
    public void pushNotificationToCore(String serviceId, FromDeviceRpcResponse response, TbQueueCallback callback) {
        if (isUnknownService(ServiceType.TB_CORE, serviceId)) {
            skipNotificationToUnknownService(ServiceType.TB_CORE, serviceId, callback);
            return;
        }
        TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_CORE, serviceId);
        log.trace("PUSHING msg: {} to core: {}", response, tpi);
        var builder = prepareRPCResponseProto(response);
        ToCoreNotificationMsg msg = ToCoreNotificationMsg.newBuilder().setFromDeviceRpcResponse(builder).build();
        producerProvider.getTbCoreNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(response.getId(), msg), callback);
        toCoreNfs.incrementAndGet();
    }

    @Override
    public void pushNotificationToCore(String targetServiceId, TransportProtos.RestApiCallResponseMsgProto responseMsgProto, TbQueueCallback callback) {
        if (isUnknownService(ServiceType.TB_CORE, targetServiceId)) {
            skipNotificationToUnknownService(ServiceType.TB_CORE, targetServiceId, callback);
            return;
        }
        TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_CORE, targetServiceId);
        ToCoreNotificationMsg msg = ToCoreNotificationMsg.newBuilder().setRestApiCallResponseMsg(responseMsgProto).build();
        producerProvider.getTbCoreNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), msg), callback);
        toCoreNfs.incrementAndGet();
    }

    /**
     * Per-service notification topics ({@code <notifications-topic>.<serviceId>}) are auto-created by the producer on
     * first send. A {@code serviceId} that is not a member of the cluster - e.g. a stale node id or a value injected
     * via message metadata - would therefore create an orphan topic that nobody ever consumes and that is never
     * cleaned up. To prevent that, notifications whose target service id is not a current member of the cluster are
     * skipped.
     * <p>
     * This is a safety net for never-real ids, not a precise gatekeeper, so it is deliberately lenient. A service id is
     * treated as known if it is either a current member ({@link PartitionService#isKnownServiceId}) or a recently seen
     * one ({@link #recentlySeenServices}). The recently-seen grace covers nodes that are briefly absent from the live
     * snapshot - a discovery-propagation lag, a rolling restart or a transient scale-down - so legitimate replies to
     * them are not dropped; genuine non-delivery to a node that is actually gone is already handled by the caller-side
     * RPC/REST timeout. The check also fails open while the cluster topology is not yet known (empty/absent membership,
     * e.g. right after startup).
     */
    private boolean isUnknownService(ServiceType serviceType, String serviceId) {
        if (serviceId == null || serviceId.isEmpty()) {
            return true;
        }
        if (partitionService.isKnownServiceId(serviceType, serviceId)) {
            return false; // currently a live member
        }
        Set<String> serviceIds = partitionService.getAllServiceIds(serviceType);
        if (serviceIds == null || serviceIds.isEmpty()) {
            return false; // topology not known yet - fail open
        }
        return !recentlySeenServices.contains(recentlySeenServiceKey(serviceType, serviceId));
    }

    private void skipNotificationToUnknownService(ServiceType serviceType, String serviceId, TbQueueCallback callback) {
        log.debug("Skipping notification push to unknown {} service id [{}]", serviceType, serviceId);
        skippedUnknownServiceNfs.incrementAndGet();
        if (callback != null) {
            // Deliberate skip - the target is not a cluster member. Complete the callback as a no-op success,
            // matching pushNotificationToTransport, so callers don't treat an intentional skip as a delivery error.
            callback.onSuccess(null);
        }
    }

    /**
     * Records every observed cluster member so that {@link #isUnknownService} can grace a service id that has dropped
     * out of the live snapshot (propagation lag, rolling restart, transient scale-down) instead of dropping
     * notifications to it. Bounded by {@link #RECENTLY_SEEN_SERVICES_MAX_SIZE} with LRU eviction, so an id that is gone
     * for good eventually ages out and the guard tightens again. Discovery events are change-only, so this never
     * removes entries - it only adds; the live-snapshot check in {@link #isUnknownService} stays authoritative for
     * current members.
     */
    @EventListener
    public void onServiceListChanged(ServiceListChangedEvent event) {
        rememberSeenService(event.getCurrentService());
        List<TransportProtos.ServiceInfo> otherServices = event.getOtherServices();
        if (otherServices != null) {
            otherServices.forEach(this::rememberSeenService);
        }
    }

    private void rememberSeenService(TransportProtos.ServiceInfo serviceInfo) {
        if (serviceInfo == null) {
            return;
        }
        String serviceId = serviceInfo.getServiceId();
        if (serviceId == null || serviceId.isEmpty()) {
            return;
        }
        for (String serviceType : serviceInfo.getServiceTypesList()) {
            recentlySeenServices.add(recentlySeenServiceKey(serviceType, serviceId));
        }
    }

    private static String recentlySeenServiceKey(ServiceType serviceType, String serviceId) {
        return recentlySeenServiceKey(serviceType.name(), serviceId);
    }

    private static String recentlySeenServiceKey(String serviceType, String serviceId) {
        return serviceType + ":" + serviceId;
    }

    @Override
    public void pushMsgToRuleEngine(TopicPartitionInfo tpi, UUID msgId, ToRuleEngineMsg msg, TbQueueCallback callback) {
        log.trace("PUSHING msg: {} to:{}", msg, tpi);
        producerProvider.getRuleEngineMsgProducer().send(tpi, new TbProtoQueueMsg<>(msgId, msg), callback);
        toRuleEngineMsgs.incrementAndGet();
    }

    @Override
    public void pushMsgToRuleEngine(TenantId tenantId, EntityId entityId, TbMsg tbMsg, TbQueueCallback callback) {
        pushMsgToRuleEngine(tenantId, entityId, tbMsg, false, callback);
    }

    @Override
    public void pushMsgToRuleEngine(TenantId tenantId, EntityId entityId, TbMsg tbMsg, boolean useQueueFromTbMsg, TbQueueCallback callback) {
        if (tenantId == null || tenantId.isNullUid()) {
            if (entityId.getEntityType().equals(EntityType.TENANT)) {
                tenantId = TenantId.fromUUID(entityId.getId());
            } else {
                log.warn("[{}][{}] Received invalid message: {}", tenantId, entityId, tbMsg);
                return;
            }
        } else {
            HasRuleEngineProfile ruleEngineProfile = getRuleEngineProfileForEntityOrElseNull(tenantId, entityId, tbMsg);
            tbMsg = transformMsg(tbMsg, ruleEngineProfile, useQueueFromTbMsg);
        }
        ruleEngineProducerService.sendToRuleEngine(producerProvider.getRuleEngineMsgProducer(), tenantId, tbMsg, callback);
        toRuleEngineMsgs.incrementAndGet();
    }

    HasRuleEngineProfile getRuleEngineProfileForEntityOrElseNull(TenantId tenantId, EntityId entityId, TbMsg tbMsg) {
        if (entityId.getEntityType().equals(EntityType.DEVICE)) {
            if (TbMsgType.ENTITY_DELETED.equals(tbMsg.getInternalType())) {
                try {
                    Device deletedDevice = JacksonUtil.fromString(tbMsg.getData(), Device.class);
                    if (deletedDevice == null) {
                        return null;
                    }
                    return deviceProfileCache.get(tenantId, deletedDevice.getDeviceProfileId());
                } catch (Exception e) {
                    log.warn("[{}][{}] Failed to deserialize device: {}", tenantId, entityId, tbMsg, e);
                    return null;
                }
            } else {
                return deviceProfileCache.get(tenantId, new DeviceId(entityId.getId()));
            }
        } else if (entityId.getEntityType().equals(EntityType.DEVICE_PROFILE)) {
            return deviceProfileCache.get(tenantId, new DeviceProfileId(entityId.getId()));
        } else if (entityId.getEntityType().equals(EntityType.ASSET)) {
            if (TbMsgType.ENTITY_DELETED.equals(tbMsg.getInternalType())) {
                try {
                    Asset deletedAsset = JacksonUtil.fromString(tbMsg.getData(), Asset.class);
                    if (deletedAsset == null) {
                        return null;
                    }
                    return assetProfileCache.get(tenantId, deletedAsset.getAssetProfileId());
                } catch (Exception e) {
                    log.warn("[{}][{}] Failed to deserialize asset: {}", tenantId, entityId, tbMsg, e);
                    return null;
                }
            } else {
                return assetProfileCache.get(tenantId, new AssetId(entityId.getId()));
            }
        } else if (entityId.getEntityType().equals(EntityType.ASSET_PROFILE)) {
            return assetProfileCache.get(tenantId, new AssetProfileId(entityId.getId()));
        }
        return null;
    }

    private TbMsg transformMsg(TbMsg tbMsg, HasRuleEngineProfile ruleEngineProfile, boolean useQueueFromTbMsg) {
        if (ruleEngineProfile != null) {
            RuleChainId targetRuleChainId = ruleEngineProfile.getDefaultRuleChainId();
            String targetQueueName = useQueueFromTbMsg ? tbMsg.getQueueName() : ruleEngineProfile.getDefaultQueueName();

            boolean isRuleChainTransform = targetRuleChainId != null && !targetRuleChainId.equals(tbMsg.getRuleChainId());
            boolean isQueueTransform = targetQueueName != null && !targetQueueName.equals(tbMsg.getQueueName());

            if (isRuleChainTransform && isQueueTransform) {
                tbMsg = tbMsg.transform()
                        .queueName(targetQueueName)
                        .ruleChainId(targetRuleChainId)
                        .build();
            } else if (isRuleChainTransform) {
                tbMsg = tbMsg.transform()
                        .ruleChainId(targetRuleChainId)
                        .build();
            } else if (isQueueTransform) {
                tbMsg = tbMsg.transform(targetQueueName);
            }
        }
        return tbMsg;
    }

    @Override
    public void pushNotificationToRuleEngine(String serviceId, FromDeviceRpcResponse response, TbQueueCallback callback) {
        if (isUnknownService(ServiceType.TB_RULE_ENGINE, serviceId)) {
            skipNotificationToUnknownService(ServiceType.TB_RULE_ENGINE, serviceId, callback);
            return;
        }
        TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, serviceId);
        log.trace("PUSHING msg: {} to rule engine: {}", response, tpi);
        var builder = prepareRPCResponseProto(response);
        ToRuleEngineNotificationMsg msg = ToRuleEngineNotificationMsg.newBuilder().setFromDeviceRpcResponse(builder).build();
        producerProvider.getRuleEngineNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(response.getId(), msg), callback);
        toRuleEngineNfs.incrementAndGet();
    }

    @Override
    public void pushNotificationToTransport(String serviceId, ToTransportMsg response, TbQueueCallback callback) {
        if (isUnknownService(ServiceType.TB_TRANSPORT, serviceId)) {
            skipNotificationToUnknownService(ServiceType.TB_TRANSPORT, serviceId, callback);
            return;
        }
        TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, serviceId);
        log.trace("PUSHING msg: {} to:{}", response, tpi);
        producerProvider.getTransportNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), response), callback);
        toTransportNfs.incrementAndGet();
    }

    @Override
    public void pushMsgToCalculatedFields(TenantId tenantId, EntityId entityId, ToCalculatedFieldMsg msg, TbQueueCallback callback) {
        TopicPartitionInfo tpi = partitionService.resolve(ServiceType.TB_RULE_ENGINE, DataConstants.CF_QUEUE_NAME, tenantId, entityId);
        pushMsgToCalculatedFields(tpi, UUID.randomUUID(), msg, callback);
    }

    @Override
    public void pushMsgToCalculatedFields(TopicPartitionInfo tpi, UUID msgId, ToCalculatedFieldMsg msg, TbQueueCallback callback) {
        log.trace("PUSHING msg: {} to:{}", msg, tpi);
        producerProvider.getCalculatedFieldsMsgProducer().send(tpi, new TbProtoQueueMsg<>(msgId, msg), callback);
        toRuleEngineMsgs.incrementAndGet(); // TODO: add separate counter when we will have new ServiceType.CALCULATED_FIELDS
    }

    @Override
    public void broadcastEntityStateChangeEvent(TenantId tenantId, EntityId entityId, ComponentLifecycleEvent state) {
        log.trace("[{}] Processing {} state change event: {}", tenantId, entityId.getEntityType(), state);
        broadcast(new ComponentLifecycleMsg(tenantId, entityId, state));
    }

    @Override
    public void onDeviceProfileChange(DeviceProfile deviceProfile, DeviceProfile oldDeviceProfile, TbQueueCallback callback) {
        boolean isFirmwareChanged = false;
        boolean isSoftwareChanged = false;
        if (oldDeviceProfile != null) {
            isFirmwareChanged = !Objects.equals(deviceProfile.getFirmwareId(), oldDeviceProfile.getFirmwareId());
            isSoftwareChanged = !Objects.equals(deviceProfile.getSoftwareId(), oldDeviceProfile.getSoftwareId());
        }
        broadcastEntityChangeToTransport(deviceProfile.getTenantId(), deviceProfile.getId(), deviceProfile, callback);
        broadcastEntityStateChangeEvent(deviceProfile.getTenantId(), deviceProfile.getId(),
                oldDeviceProfile == null ? ComponentLifecycleEvent.CREATED : ComponentLifecycleEvent.UPDATED);
        otaPackageStateService.update(deviceProfile, isFirmwareChanged, isSoftwareChanged);
    }

    @Override
    public void onTenantProfileChange(TenantProfile tenantProfile, TbQueueCallback callback) {
        broadcastEntityChangeToTransport(TenantId.SYS_TENANT_ID, tenantProfile.getId(), tenantProfile, callback);
    }

    @Override
    public void onTenantChange(Tenant tenant, TbQueueCallback callback) {
        broadcastEntityChangeToTransport(TenantId.SYS_TENANT_ID, tenant.getId(), tenant, callback);
    }

    @Override
    public void onApiStateChange(ApiUsageState apiUsageState, TbQueueCallback callback) {
        broadcastEntityChangeToTransport(apiUsageState.getTenantId(), apiUsageState.getId(), apiUsageState, callback);
        broadcast(new ComponentLifecycleMsg(apiUsageState.getTenantId(), apiUsageState.getId(), ComponentLifecycleEvent.UPDATED));
    }

    @Override
    public void onDeviceProfileDelete(DeviceProfile entity, TbQueueCallback callback) {
        broadcastEntityDeleteToTransport(entity.getTenantId(), entity.getId(), entity.getName(), callback);
    }

    @Override
    public void onTenantProfileDelete(TenantProfile entity, TbQueueCallback callback) {
        broadcastEntityDeleteToTransport(TenantId.SYS_TENANT_ID, entity.getId(), entity.getName(), callback);
    }

    @Override
    public void onTenantDelete(Tenant entity, TbQueueCallback callback) {
        broadcastEntityDeleteToTransport(TenantId.SYS_TENANT_ID, entity.getId(), entity.getName(), callback);
    }

    @Override
    public void onDeviceDeleted(TenantId tenantId, Device device, TbQueueCallback callback) {
        DeviceId deviceId = device.getId();
        gatewayNotificationsService.onDeviceDeleted(device);
        broadcastEntityDeleteToTransport(tenantId, deviceId, device.getName(), callback);
        sendDeviceStateServiceEvent(tenantId, deviceId, false, false, true);
        broadcastEntityStateChangeEvent(tenantId, deviceId, ComponentLifecycleEvent.DELETED);
    }

    @Override
    public void onAssetDeleted(TenantId tenantId, Asset asset, TbQueueCallback callback) {
        AssetId assetId = asset.getId();
        broadcastEntityStateChangeEvent(tenantId, assetId, ComponentLifecycleEvent.DELETED);
    }

    @Override
    public void onDeviceAssignedToTenant(TenantId oldTenantId, Device device) {
        onDeviceDeleted(oldTenantId, device, null);
        sendDeviceStateServiceEvent(device.getTenantId(), device.getId(), true, false, false);
    }

    @Override
    public void onDeviceCertificateRevoked(TenantId tenantId, String certificateTbsHash, TbQueueCallback callback) {
        log.trace("[{}] Processing revoked device certificate [{}]", tenantId, certificateTbsHash);
        X509CertificateRevokedMsg revokedMsg = X509CertificateRevokedMsg.newBuilder()
                .setTenantIdMSB(tenantId.getId().getMostSignificantBits())
                .setTenantIdLSB(tenantId.getId().getLeastSignificantBits())
                .setCertificateTbsHash(certificateTbsHash)
                .build();
        ToTransportMsg transportMsg = ToTransportMsg.newBuilder().setX509CertificateRevokedMsg(revokedMsg).build();
        // Not filtered to CoAP and LwM2M: the service info drops a service's transports when it is regenerated
        broadcast(transportMsg, callback);
    }

    @Override
    public void onResourceChange(TbResourceInfo resource, TbQueueCallback callback) {
        TenantId tenantId = resource.getTenantId();
        TbResourceId resourceId = resource.getId();
        if (resource.getResourceType() == ResourceType.LWM2M_MODEL) {
            log.trace("[{}][{}][{}] Processing change resource", tenantId, resource.getResourceType(), resource.getResourceKey());
            ResourceUpdateMsg resourceUpdateMsg = ResourceUpdateMsg.newBuilder()
                    .setTenantIdMSB(tenantId.getId().getMostSignificantBits())
                    .setTenantIdLSB(tenantId.getId().getLeastSignificantBits())
                    .setResourceType(resource.getResourceType().name())
                    .setResourceKey(resource.getResourceKey())
                    .build();
            ToTransportMsg transportMsg = ToTransportMsg.newBuilder().setResourceUpdateMsg(resourceUpdateMsg).build();
            broadcast(transportMsg, DataConstants.LWM2M_TRANSPORT_NAME, callback);
        }
        broadcastEntityStateChangeEvent(tenantId, resourceId, ComponentLifecycleEvent.UPDATED);
    }

    @Override
    public void onResourceDeleted(TbResourceInfo resource, TbQueueCallback callback) {
        if (resource.getResourceType() == ResourceType.LWM2M_MODEL) {
            log.trace("[{}][{}][{}] Processing delete resource", resource.getTenantId(), resource.getResourceType(), resource.getResourceKey());
            ResourceDeleteMsg resourceDeleteMsg = ResourceDeleteMsg.newBuilder()
                    .setTenantIdMSB(resource.getTenantId().getId().getMostSignificantBits())
                    .setTenantIdLSB(resource.getTenantId().getId().getLeastSignificantBits())
                    .setResourceType(resource.getResourceType().name())
                    .setResourceKey(resource.getResourceKey())
                    .build();
            ToTransportMsg transportMsg = ToTransportMsg.newBuilder().setResourceDeleteMsg(resourceDeleteMsg).build();
            broadcast(transportMsg, DataConstants.LWM2M_TRANSPORT_NAME, callback);
        }
        broadcastEntityStateChangeEvent(resource.getTenantId(), resource.getId(), ComponentLifecycleEvent.DELETED);
    }

    @Override
    public void onUserUpdated(User user, User oldUser) {
        if (oldUser != null && !Objects.equals(user.getCustomMenuId(), oldUser.getCustomMenuId())) {
            UserId userId = user.getId();
            broadcastToCore(TransportProtos.ToCoreNotificationMsg.newBuilder()
                    .setCustomMenuCacheInvalidateMsg(TransportProtos.CustomMenuCacheInvalidateMsg.newBuilder()
                            .setUserIdMSB(userId.getId().getMostSignificantBits())
                            .setUserIdLSB(userId.getId().getLeastSignificantBits())
                            .build())
                    .build());
        }
    }

    @Override
    public void onCustomerUpdated(Customer customer, Customer oldCustomer) {
        if (oldCustomer != null && !Objects.equals(customer.getCustomMenuId(), oldCustomer.getCustomMenuId())) {
            CustomerId customerId = customer.getId();
            broadcastToCore(TransportProtos.ToCoreNotificationMsg.newBuilder()
                    .setCustomMenuCacheInvalidateMsg(TransportProtos.CustomMenuCacheInvalidateMsg.newBuilder()
                            .setCustomerIdMSB(customerId.getId().getMostSignificantBits())
                            .setCustomerIdLSB(customerId.getId().getLeastSignificantBits())
                            .build())
                    .build());
        }
        ComponentLifecycleMsg msg = ComponentLifecycleMsg.builder()
                .tenantId(customer.getTenantId())
                .entityId(customer.getId())
                .event(oldCustomer == null ? ComponentLifecycleEvent.CREATED : ComponentLifecycleEvent.UPDATED)
                .ownerChanged(oldCustomer != null && !customer.getOwnerId().equals(oldCustomer.getOwnerId()))
                .build();
        broadcast(msg);
    }

    private <T> void broadcastEntityChangeToTransport(TenantId tenantId, EntityId entityid, T entity, TbQueueCallback callback) {
        String entityName = (entity instanceof HasName) ? ((HasName) entity).getName() : entity.getClass().getName();
        log.trace("[{}][{}][{}] Processing [{}] change event", tenantId, entityid.getEntityType(), entityid.getId(), entityName);
        ToTransportMsg transportMsg = ToTransportMsg.newBuilder().setEntityUpdateMsg(ProtoUtils.toEntityUpdateProto(entity)).build();
        broadcast(transportMsg, callback);
    }

    private void broadcastEntityDeleteToTransport(TenantId tenantId, EntityId entityId, String name, TbQueueCallback callback) {
        log.trace("[{}][{}][{}] Processing [{}] delete event", tenantId, entityId.getEntityType(), entityId.getId(), name);
        EntityDeleteMsg entityDeleteMsg = EntityDeleteMsg.newBuilder()
                .setEntityType(entityId.getEntityType().name())
                .setEntityIdMSB(entityId.getId().getMostSignificantBits())
                .setEntityIdLSB(entityId.getId().getLeastSignificantBits())
                .build();
        ToTransportMsg transportMsg = ToTransportMsg.newBuilder().setEntityDeleteMsg(entityDeleteMsg).build();
        broadcast(transportMsg, callback);
    }

    private void broadcast(ToTransportMsg transportMsg, TbQueueCallback callback) {
        Set<String> tbTransportServices = partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT);
        broadcast(transportMsg, tbTransportServices, callback);
    }

    private void broadcast(ToTransportMsg transportMsg, String transportType, TbQueueCallback callback) {
        Set<String> tbTransportServices = partitionService.getAllServices(ServiceType.TB_TRANSPORT).stream()
                .filter(info -> info.getTransportsList().contains(transportType))
                .map(TransportProtos.ServiceInfo::getServiceId).collect(Collectors.toSet());
        broadcast(transportMsg, tbTransportServices, callback);
    }

    private void broadcast(ToTransportMsg transportMsg, Set<String> tbTransportServices, TbQueueCallback callback) {
        TbQueueProducer<TbProtoQueueMsg<ToTransportMsg>> toTransportNfProducer = producerProvider.getTransportNotificationsMsgProducer();
        TbQueueCallback proxyCallback = callback != null ? new MultipleTbQueueCallbackWrapper(tbTransportServices.size(), callback) : null;
        for (String transportServiceId : tbTransportServices) {
            TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, transportServiceId);
            toTransportNfProducer.send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), transportMsg), proxyCallback);
            toTransportNfs.incrementAndGet();
        }
    }

    @Override
    public void pushMsgToEdge(TenantId tenantId, EntityId entityId, ToEdgeMsg msg, TbQueueCallback callback) {
        TopicPartitionInfo tpi = partitionService.resolve(ServiceType.TB_CORE, DataConstants.EDGE_QUEUE_NAME, tenantId, entityId);
        TbQueueProducer<TbProtoQueueMsg<ToEdgeMsg>> toEdgeProducer = producerProvider.getTbEdgeMsgProducer();
        toEdgeProducer.send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), msg), callback);
        toEdgeMsgs.incrementAndGet();
    }

    @Override
    public void onEdgeHighPriorityMsg(EdgeHighPriorityMsg msg) {
        log.trace("[{}] Processing edge event for edgeId: {}", msg.getTenantId(), msg.getEdgeEvent().getEdgeId());
        ToEdgeNotificationMsg toEdgeNotificationMsg = ToEdgeNotificationMsg.newBuilder().setEdgeHighPriority(toProto(msg)).build();
        processEdgeNotification(msg.getEdgeEvent().getEdgeId(), toEdgeNotificationMsg);
    }

    @Override
    public void onEdgeEventUpdate(EdgeEventUpdateMsg msg) {
        log.trace("[{}] Processing edge event update for edgeId: {}", msg.getTenantId(), msg.getEdgeId());
        ToEdgeNotificationMsg toEdgeNotificationMsg = ToEdgeNotificationMsg.newBuilder().setEdgeEventUpdate(toProto(msg)).build();
        processEdgeNotification(msg.getEdgeId(), toEdgeNotificationMsg);
    }

    @Override
    public void onEdgeStateChangeEvent(ComponentLifecycleMsg msg) {
        log.trace("[{}] Processing {} state change event: {}", msg.getTenantId(), EntityType.EDGE, msg.getEvent());
        ComponentLifecycleMsgProto componentLifecycleMsgProto = toProto(msg);
        ToEdgeNotificationMsg toEdgeNotificationMsg = ToEdgeNotificationMsg.newBuilder().setComponentLifecycle(componentLifecycleMsgProto).build();
        processEdgeNotification((EdgeId) msg.getEntityId(), toEdgeNotificationMsg);
    }

    @Override
    public void pushEdgeSyncRequestToEdge(ToEdgeSyncRequest request) {
        log.trace("[{}] Processing edge sync request for edgeId: {}", request.getTenantId(), request.getEdgeId());
        ToEdgeNotificationMsg toEdgeNotificationMsg = ToEdgeNotificationMsg.newBuilder().setToEdgeSyncRequest(toProto(request)).build();
        processEdgeNotification(request.getEdgeId(), toEdgeNotificationMsg);
    }

    @Override
    public void pushEdgeSyncResponseToCore(FromEdgeSyncResponse response, String requestServiceId) {
        log.trace("[{}] Processing edge sync response for edgeId: {}", response.getTenantId(), response.getEdgeId());
        ToEdgeNotificationMsg toEdgeNotificationMsg = ToEdgeNotificationMsg.newBuilder().setFromEdgeSyncResponse(toProto(response)).build();
        pushMsgToEdgeNotification(toEdgeNotificationMsg, requestServiceId);
    }

    private void processEdgeNotification(EdgeId edgeId, ToEdgeNotificationMsg toEdgeNotificationMsg) {
        if (edgesEnabled) {
            var serviceIdOpt = Optional.ofNullable(edgeIdServiceIdCache.get(edgeId));
            serviceIdOpt.ifPresentOrElse(
                    serviceId -> pushMsgToEdgeNotification(toEdgeNotificationMsg, serviceId.get()),
                    () -> broadcastEdgeNotification(edgeId, toEdgeNotificationMsg)
            );
        } else {
            log.trace("Edges disabled. Ignoring edge notification {} for edgeId: {}", toEdgeNotificationMsg, edgeId);
        }
    }

    private void pushMsgToEdgeNotification(ToEdgeNotificationMsg toEdgeNotificationMsg, String serviceId) {
        TopicPartitionInfo tpi = topicService.getEdgeNotificationsTopic(serviceId);
        TbQueueProducer<TbProtoQueueMsg<ToEdgeNotificationMsg>> toEdgeNotificationProducer = producerProvider.getTbEdgeNotificationsMsgProducer();
        toEdgeNotificationProducer.send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), toEdgeNotificationMsg), null);
        toEdgeNfs.incrementAndGet();
    }

    private void broadcastEdgeNotification(EdgeId edgeId, ToEdgeNotificationMsg toEdgeNotificationMsg) {
        TbQueueProducer<TbProtoQueueMsg<ToEdgeNotificationMsg>> toEdgeNotificationProducer = producerProvider.getTbEdgeNotificationsMsgProducer();
        Set<String> serviceIds = partitionService.getAllServiceIds(ServiceType.TB_CORE);
        for (String serviceId : serviceIds) {
            TopicPartitionInfo tpi = topicService.getEdgeNotificationsTopic(serviceId);
            toEdgeNotificationProducer.send(tpi, new TbProtoQueueMsg<>(edgeId.getId(), toEdgeNotificationMsg), null);
            toEdgeNfs.incrementAndGet();
        }
    }

    @Override
    public void broadcast(ComponentLifecycleMsg msg) {
        ComponentLifecycleMsgProto componentLifecycleMsgProto = toProto(msg);
        TbQueueProducer<TbProtoQueueMsg<ToRuleEngineNotificationMsg>> toRuleEngineProducer = producerProvider.getRuleEngineNotificationsMsgProducer();
        Set<String> tbRuleEngineServices = partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE);
        EntityType entityType = msg.getEntityId().getEntityType();

        boolean toIntegrationExecutor = entityType.isOneOf(EntityType.CONVERTER, EntityType.INTEGRATION);

        if (entityType.isOneOf(EntityType.TENANT, EntityType.TENANT_PROFILE, EntityType.DEVICE_PROFILE, EntityType.ASSET_PROFILE,
                EntityType.DEVICE, EntityType.ASSET) || toIntegrationExecutor) {
            TbQueueProducer<TbProtoQueueMsg<ToIntegrationExecutorNotificationMsg>> toIeNfProducer = producerProvider.getTbIntegrationExecutorNotificationsMsgProducer();
            Set<String> tbIeServices = partitionService.getAllServiceIds(ServiceType.TB_INTEGRATION_EXECUTOR);
            tbIeServices.addAll(partitionService.getAllServiceIds(ServiceType.TB_CORE));
            for (String serviceId : tbIeServices) {
                TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_INTEGRATION_EXECUTOR, serviceId);
                ToIntegrationExecutorNotificationMsg toIeMsg = ToIntegrationExecutorNotificationMsg.newBuilder().setComponentLifecycle(componentLifecycleMsgProto).build();
                toIeNfProducer.send(tpi, new TbProtoQueueMsg<>(msg.getEntityId().getId(), toIeMsg), null);
                toIntegrationExecutorNfs.incrementAndGet();
            }
        }

        boolean toCore = entityType.isOneOf(
                EntityType.TENANT,
                EntityType.API_USAGE_STATE,
                EntityType.ENTITY_VIEW,
                EntityType.NOTIFICATION_RULE,
                EntityType.CALCULATED_FIELD,
                EntityType.TENANT_PROFILE,
                EntityType.DEVICE_PROFILE,
                EntityType.ASSET_PROFILE,
                EntityType.JOB,
                EntityType.CALCULATED_FIELD,
                EntityType.TB_RESOURCE,
                EntityType.CUSTOMER,
                EntityType.USER)
                || (entityType == EntityType.ASSET && msg.getEvent() == ComponentLifecycleEvent.UPDATED)
                || (entityType == EntityType.DEVICE && msg.getEvent() == ComponentLifecycleEvent.UPDATED);

        boolean toRuleEngine = !toIntegrationExecutor;

        boolean toTbReport = entityType.isOneOf(EntityType.JOB, EntityType.TENANT);
        Set<String> tbReportServices = partitionService.getAllServiceIds(ServiceType.TB_REPORT);

        if (toCore) {
            TbQueueProducer<TbProtoQueueMsg<ToCoreNotificationMsg>> toCoreNfProducer = producerProvider.getTbCoreNotificationsMsgProducer();
            Set<String> tbCoreServices = partitionService.getAllServiceIds(ServiceType.TB_CORE);
            for (String serviceId : tbCoreServices) {
                TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_CORE, serviceId);
                ToCoreNotificationMsg toCoreMsg = ToCoreNotificationMsg.newBuilder().setComponentLifecycle(componentLifecycleMsgProto).build();
                toCoreNfProducer.send(tpi, new TbProtoQueueMsg<>(msg.getEntityId().getId(), toCoreMsg), null);
                toCoreNfs.incrementAndGet();
            }
            // No need to push notifications twice
            tbRuleEngineServices.removeAll(tbCoreServices);
            tbReportServices.removeAll(tbCoreServices);
        }
        if (toRuleEngine) {
            for (String serviceId : tbRuleEngineServices) {
                TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, serviceId);
                ToRuleEngineNotificationMsg toRuleEngineMsg = ToRuleEngineNotificationMsg.newBuilder().setComponentLifecycle(componentLifecycleMsgProto).build();
                toRuleEngineProducer.send(tpi, new TbProtoQueueMsg<>(msg.getEntityId().getId(), toRuleEngineMsg), null);
                toRuleEngineNfs.incrementAndGet();
            }
            tbReportServices.removeAll(tbRuleEngineServices);
        }
        if (toTbReport) {
            ToTbReportNotificationMsg toTbReportMsg = ToTbReportNotificationMsg.newBuilder()
                    .setComponentLifecycleMsg(componentLifecycleMsgProto)
                    .build();
            for (String serviceId : tbReportServices) {
                TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_REPORT, serviceId);
                producerProvider.getTbReportNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(msg.getEntityId().getId(), toTbReportMsg), null);
            }
        }
    }

    @Scheduled(fixedDelayString = "${cluster.stats.print_interval_ms}")
    public void printStats() {
        if (statsEnabled) {
            int toCoreMsgCnt = toCoreMsgs.getAndSet(0);
            int toCoreNfsCnt = toCoreNfs.getAndSet(0);
            int toIeNfsCnt = toIntegrationExecutorNfs.getAndSet(0);
            int toRuleEngineMsgsCnt = toRuleEngineMsgs.getAndSet(0);
            int toRuleEngineNfsCnt = toRuleEngineNfs.getAndSet(0);
            int toTransportNfsCnt = toTransportNfs.getAndSet(0);
            int toEdgeMsgCnt = toEdgeMsgs.getAndSet(0);
            int toEdgeNfsCnt = toEdgeNfs.getAndSet(0);
            int skippedUnknownServiceNfsCnt = skippedUnknownServiceNfs.getAndSet(0);
            if (toCoreMsgCnt > 0 || toCoreNfsCnt > 0 || toIeNfsCnt > 0 || toRuleEngineMsgsCnt > 0 || toRuleEngineNfsCnt > 0 || toTransportNfsCnt > 0 || toEdgeMsgCnt > 0 || toEdgeNfsCnt > 0 || skippedUnknownServiceNfsCnt > 0) {
                log.info("To TbCore: [{}] messages [{}] notifications; To TbRuleEngine: [{}] messages [{}] notifications; To Transport: [{}] notifications; " +
                                "To Integration Executor: [{}] notifications; To Edge: [{}] messages [{}] notifications; Skipped notifications to unknown service id: [{}]",
                        toCoreMsgCnt, toCoreNfsCnt, toRuleEngineMsgsCnt, toRuleEngineNfsCnt, toTransportNfsCnt, toIeNfsCnt, toEdgeMsgCnt, toEdgeNfsCnt, skippedUnknownServiceNfsCnt);
            }
        }
    }

    private void sendDeviceStateServiceEvent(TenantId tenantId, DeviceId deviceId, boolean added, boolean updated, boolean deleted) {
        DeviceStateServiceMsgProto.Builder builder = DeviceStateServiceMsgProto.newBuilder();
        builder.setTenantIdMSB(tenantId.getId().getMostSignificantBits());
        builder.setTenantIdLSB(tenantId.getId().getLeastSignificantBits());
        builder.setDeviceIdMSB(deviceId.getId().getMostSignificantBits());
        builder.setDeviceIdLSB(deviceId.getId().getLeastSignificantBits());
        builder.setAdded(added);
        builder.setUpdated(updated);
        builder.setDeleted(deleted);
        DeviceStateServiceMsgProto msg = builder.build();
        pushMsgToCore(tenantId, deviceId, ToCoreMsg.newBuilder().setDeviceStateServiceMsg(msg).build(), null);
    }

    @Override
    public void onDeviceUpdated(Device entity, Device old) {
        var created = old == null;
        broadcastEntityChangeToTransport(entity.getTenantId(), entity.getId(), entity, null);

        var msg = ComponentLifecycleMsg.builder()
                .tenantId(entity.getTenantId())
                .entityId(entity.getId())
                .profileId(entity.getDeviceProfileId())
                .name(entity.getName());
        if (created) {
            msg.event(ComponentLifecycleEvent.CREATED);
        } else {
            boolean deviceNameChanged = !entity.getName().equals(old.getName());
            if (deviceNameChanged) {
                gatewayNotificationsService.onDeviceUpdated(entity, old);
            }
            boolean deviceProfileChanged = !entity.getDeviceProfileId().equals(old.getDeviceProfileId());
            if (deviceNameChanged || deviceProfileChanged) {
                pushMsgToCore(new DeviceNameOrTypeUpdateMsg(entity.getTenantId(), entity.getId(), entity.getName(), entity.getType()), null);
            }
            msg.event(ComponentLifecycleEvent.UPDATED)
                    .oldProfileId(old.getDeviceProfileId())
                    .ownerChanged(!entity.getOwnerId().equals(old.getOwnerId()))
                    .oldName(old.getName());
        }
        broadcast(msg.build());
        sendDeviceStateServiceEvent(entity.getTenantId(), entity.getId(), created, !created, false);
        otaPackageStateService.update(entity);
    }

    @Override
    public void onAssetUpdated(Asset entity, Asset old) {
        var created = old == null;
        var msg = ComponentLifecycleMsg.builder()
                .tenantId(entity.getTenantId())
                .entityId(entity.getId())
                .profileId(entity.getAssetProfileId())
                .name(entity.getName());
        if (created) {
            msg.event(ComponentLifecycleEvent.CREATED);
        } else {
            msg.event(ComponentLifecycleEvent.UPDATED)
                    .oldProfileId(old.getAssetProfileId())
                    .ownerChanged(!entity.getOwnerId().equals(old.getOwnerId()))
                    .oldName(old.getName());
        }
        broadcast(msg.build());
    }

    @Override
    public void onCalculatedFieldUpdated(CalculatedField calculatedField, CalculatedField oldCalculatedField, TbQueueCallback callback) {
        broadcastEntityStateChangeEvent(calculatedField.getTenantId(), calculatedField.getId(), oldCalculatedField == null ? ComponentLifecycleEvent.CREATED : ComponentLifecycleEvent.UPDATED);
    }

    @Override
    public void onCalculatedFieldDeleted(CalculatedField calculatedField, TbQueueCallback callback) {
        broadcastEntityStateChangeEvent(calculatedField.getTenantId(), calculatedField.getId(), ComponentLifecycleEvent.DELETED);
    }

    @Override
    public void onRelationUpdated(TenantId tenantId, EntityRelation entityRelation, TbQueueCallback callback) {
        ComponentLifecycleMsg msg = ComponentLifecycleMsg.builder()
                .tenantId(tenantId)
                .entityId(entityRelation.getFrom())
                .event(ComponentLifecycleEvent.RELATION_UPDATED)
                .info(JacksonUtil.valueToTree(entityRelation))
                .build();
        broadcast(msg);
    }

    @Override
    public void onRelationDeleted(TenantId tenantId, EntityRelation entityRelation, TbQueueCallback callback) {
        ComponentLifecycleMsg msg = ComponentLifecycleMsg.builder()
                .tenantId(tenantId)
                .entityId(entityRelation.getFrom())
                .event(ComponentLifecycleEvent.RELATION_DELETED)
                .info(JacksonUtil.valueToTree(entityRelation))
                .build();
        broadcast(msg);
    }

    @Override
    public void sendNotificationMsgToEdge(TenantId tenantId, EdgeId edgeId, EntityId entityId, String body,
                                          EdgeEventType type, EdgeEventActionType action, EdgeId originatorEdgeId) {
        sendNotificationMsgToEdge(tenantId, edgeId, entityId, body, type, action, null, null, originatorEdgeId);
    }

    @Override
    public void sendNotificationMsgToEdge(TenantId tenantId, EdgeId edgeId, EntityId entityId, String body,
                                          EdgeEventType type, EdgeEventActionType action,
                                          EntityType entityGroupType, EntityGroupId entityGroupId, EdgeId originatorEdgeId) {
        if (!edgesEnabled) {
            return;
        }
        if (type == null) {
            if (entityId != null) {
                type = EdgeUtils.getEdgeEventTypeByEntityType(entityId.getEntityType());
            } else {
                log.trace("[{}] entity id and type are null. Ignoring this notification", tenantId);
                return;
            }
            if (type == null) {
                log.trace("[{}] edge event type is null. Ignoring this notification [{}]", tenantId, entityId);
                return;
            }
        }
        EdgeNotificationMsgProto.Builder builder = EdgeNotificationMsgProto.newBuilder();
        builder.setTenantIdMSB(tenantId.getId().getMostSignificantBits());
        builder.setTenantIdLSB(tenantId.getId().getLeastSignificantBits());
        builder.setType(type.name());
        builder.setAction(action.name());
        if (entityId != null) {
            builder.setEntityIdMSB(entityId.getId().getMostSignificantBits());
            builder.setEntityIdLSB(entityId.getId().getLeastSignificantBits());
            builder.setEntityType(entityId.getEntityType().name());
        }
        if (edgeId != null) {
            builder.setEdgeIdMSB(edgeId.getId().getMostSignificantBits());
            builder.setEdgeIdLSB(edgeId.getId().getLeastSignificantBits());
        }
        if (body != null) {
            builder.setBody(body);
        }
        if (entityGroupType != null) {
            builder.setEntityGroupType(entityGroupType.name());
        }
        if (entityGroupId != null) {
            builder.setEntityGroupIdMSB(entityGroupId.getId().getMostSignificantBits());
            builder.setEntityGroupIdLSB(entityGroupId.getId().getLeastSignificantBits());
        }
        if (originatorEdgeId != null) {
            builder.setOriginatorEdgeIdMSB(originatorEdgeId.getId().getMostSignificantBits());
            builder.setOriginatorEdgeIdLSB(originatorEdgeId.getId().getLeastSignificantBits());
        }
        EdgeNotificationMsgProto msg = builder.build();
        log.trace("[{}] sending notification to edge service {}", tenantId.getId(), msg);
        pushMsgToEdge(tenantId, entityId != null ? entityId : tenantId, ToEdgeMsg.newBuilder().setEdgeNotificationMsg(msg).build(), null);

        if (entityId != null && (EntityType.DEVICE.equals(entityGroupType) || EntityType.DEVICE.equals(entityId.getEntityType()))) {
            pushDeviceUpdateMessage(tenantId, edgeId, entityId, action, entityGroupType);
        }
    }

    @Override
    public void onAgentAppEvent(TenantId tenantId, AgentId agentId, AgentAppEvent event) {
        AgentAppEventDelivery delivery = event.getStartStatus() == ProcessingStartStatus.DELIVERED
                ? AgentAppEventDelivery.DELIVERED : AgentAppEventDelivery.PENDING;
        sendAgentAppEventNotification(agentId, buildAgentAppEventProto(tenantId, agentId, event, delivery));
    }

    @Override
    public void onAgentAppEventCancelled(TenantId tenantId, AgentId agentId, AgentAppEvent event) {
        sendAgentAppEventNotification(agentId, buildAgentAppEventProto(tenantId, agentId, event, AgentAppEventDelivery.CANCELLED));
    }

    @Override
    public void startAgentLogStream(TenantId tenantId, AgentAppUnitInfo unitInfo) {
        sendAgentLogStreamRequest(tenantId, unitInfo, false);
    }

    @Override
    public void stopAgentLogStream(TenantId tenantId, AgentAppUnitInfo unitInfo) {
        sendAgentLogStreamRequest(tenantId, unitInfo, true);
    }

    private void sendAgentLogStreamRequest(TenantId tenantId, AgentAppUnitInfo unitInfo, boolean stop) {
        AgentId agentId = unitInfo.getAgentId();
        LogStreamRequestProto proto = LogStreamRequestProto.newBuilder()
                .setTenantIdMSB(tenantId.getId().getMostSignificantBits())
                .setTenantIdLSB(tenantId.getId().getLeastSignificantBits())
                .setAgentIdMSB(agentId.getId().getMostSignificantBits())
                .setAgentIdLSB(agentId.getId().getLeastSignificantBits())
                .setAgentUnitIdMSB(unitInfo.getId().getId().getMostSignificantBits())
                .setAgentUnitIdLSB(unitInfo.getId().getId().getLeastSignificantBits())
                .setProjectName(unitInfo.getProjectName())
                .setUnitIdentifier(unitInfo.getIdentifier())
                .setStop(stop)
                .build();
        routeToAgent(agentId, ToAgentNotificationMsg.newBuilder().setLogStreamRequest(proto).build());
    }

    private void sendAgentAppEventNotification(AgentId agentId, AgentAppEventNotificationProto proto) {
        routeToAgent(agentId, ToAgentNotificationMsg.newBuilder().setAgentAppEventNotification(proto).build());
    }

    private void routeToAgent(AgentId agentId, ToAgentNotificationMsg msg) {
        var cached = agentIdServiceIdCache.get(agentId);
        String serviceId = cached == null ? null : cached.get();
        if (serviceId != null) {
            pushMsgToAgentNotification(msg, serviceId);
        } else {
            broadcastAgentNotification(msg);
        }
    }

    private void broadcastAgentNotification(ToAgentNotificationMsg msg) {
        Set<String> serviceIds = partitionService.getAllServiceIds(ServiceType.TB_CORE);
        for (String serviceId : serviceIds) {
            pushMsgToAgentNotification(msg, serviceId);
        }
    }

    private enum AgentAppEventDelivery { PENDING, DELIVERED, CANCELLED }

    private AgentAppEventNotificationProto buildAgentAppEventProto(TenantId tenantId, AgentId agentId,
                                                                   AgentAppEvent event, AgentAppEventDelivery delivery) {
        return AgentAppEventNotificationProto.newBuilder()
                .setTenantIdMSB(tenantId.getId().getMostSignificantBits())
                .setTenantIdLSB(tenantId.getId().getLeastSignificantBits())
                .setAgentIdMSB(agentId.getId().getMostSignificantBits())
                .setAgentIdLSB(agentId.getId().getLeastSignificantBits())
                .setApplicationIdMSB(event.getApplicationId() != null ? event.getApplicationId().getId().getMostSignificantBits() : 0)
                .setApplicationIdLSB(event.getApplicationId() != null ? event.getApplicationId().getId().getLeastSignificantBits() : 0)
                .setEventIdMSB(event.getId().getId().getMostSignificantBits())
                .setEventIdLSB(event.getId().getId().getLeastSignificantBits())
                .setActionType(event.getActionType().name())
                .setDelivered(delivery == AgentAppEventDelivery.DELIVERED)
                .setCancelled(delivery == AgentAppEventDelivery.CANCELLED)
                .build();
    }

    private void pushMsgToAgentNotification(ToAgentNotificationMsg msg, String serviceId) {
        TopicPartitionInfo tpi = topicService.getAgentNotificationsTopic(serviceId);
        TbQueueProducer<TbProtoQueueMsg<ToAgentNotificationMsg>> producer = producerProvider.getTbAgentNotificationsMsgProducer();
        producer.send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), msg), null);
    }

    @Override
    public void pushMsgToAgentBulkOps(AgentBulkAction bulkAction, BulkOperationRequest request) {
        UUID bulkActionId = bulkAction.getId().getId();
        UUID tenantId = bulkAction.getTenantId().getId();

        TransportProtos.AgentBulkOperationMsg.Builder builder = TransportProtos.AgentBulkOperationMsg.newBuilder()
                .setBulkActionIdMSB(bulkActionId.getMostSignificantBits())
                .setBulkActionIdLSB(bulkActionId.getLeastSignificantBits())
                .setTenantIdMSB(tenantId.getMostSignificantBits())
                .setTenantIdLSB(tenantId.getLeastSignificantBits())
                .setAgentProfileIdMSB(bulkAction.getAgentProfileId().getMostSignificantBits())
                .setAgentProfileIdLSB(bulkAction.getAgentProfileId().getLeastSignificantBits())
                .setApplicationProfileIdMSB(bulkAction.getApplicationProfileId().getMostSignificantBits())
                .setApplicationProfileIdLSB(bulkAction.getApplicationProfileId().getLeastSignificantBits())
                .setActionType(bulkAction.getActionType().name());

        if (request.getStepInputs() != null) {
            builder.setStepInputs(JacksonUtil.toString(request.getStepInputs()));
        }

        producerProvider.getTbAgentBulkOpsMsgProducer().send(topicService.getAgentBulkOpsTopic(),
                new TbProtoQueueMsg<>(bulkActionId, builder.build()), null);
    }

    private void pushDeviceUpdateMessage(TenantId tenantId, EdgeId edgeId, EntityId entityId, EdgeEventActionType action, EntityType entityGroupType) {
        switch (entityId.getEntityType()) {
            case ENTITY_GROUP:
                if (EntityType.DEVICE.equals(entityGroupType)) {
                    switch (action) {
                        case ASSIGNED_TO_EDGE, UNASSIGNED_FROM_EDGE ->
                                pushDeviceUpdateMessageByEntityGroupId(tenantId, new EntityGroupId(entityId.getId()), edgeId, action);
                    }
                }
                break;
            case DEVICE:
                switch (action) {
                    case ADDED_TO_ENTITY_GROUP, REMOVED_FROM_ENTITY_GROUP -> {
                        EdgeId relatedEdgeId = findRelatedEdgeIdIfAny(tenantId, entityId);
                        log.trace("{} Going to send edge update notification for device actor, device id {}, edge id {}", tenantId, entityId, relatedEdgeId);

                        pushMsgToCore(new DeviceEdgeUpdateMsg(tenantId, new DeviceId(entityId.getId()), relatedEdgeId), null);
                    }
                }
        }
    }

    private void pushDeviceUpdateMessageByEntityGroupId(TenantId tenantId, EntityGroupId entityGroupId, EdgeId edgeId, EdgeEventActionType action) {
        ListenableFuture<List<EntityId>> entityIdsFuture = entityGroupService.findAllEntityIdsAsync(tenantId, entityGroupId, new PageLink(Integer.MAX_VALUE));
        Futures.addCallback(entityIdsFuture, new FutureCallback<>() {
            @Override
            public void onSuccess(@Nullable List<EntityId> entityIds) {
                if (entityIds != null && !entityIds.isEmpty()) {
                    for (EntityId entityId : entityIds) {
                        EdgeId relatedEdgeId = edgeId;
                        if (EdgeEventActionType.UNASSIGNED_FROM_EDGE.equals(action)) {
                            relatedEdgeId = findRelatedEdgeIdIfAny(tenantId, entityId);
                        }
                        log.trace("{} Going to send edge update notification for device actor, device id {}, edge id {}", tenantId, entityId, relatedEdgeId);
                        pushMsgToCore(new DeviceEdgeUpdateMsg(tenantId, new DeviceId(entityId.getId()), relatedEdgeId), null);
                    }
                } else {
                    log.trace("{} No entities found for the provided entity group {}", tenantId, entityGroupId);
                }
            }

            @Override
            public void onFailure(Throwable th) {
                log.error("[{}] Failed to find all entity ids, entityGroupId = {}", tenantId, entityGroupId, th);
            }
        }, dbCallbackExecutor);
    }

    private EdgeId findRelatedEdgeIdIfAny(TenantId tenantId, EntityId entityId) {
        PageData<EdgeId> pageData = edgeService.findRelatedEdgeIdsByEntityId(tenantId, entityId, new PageLink(1));
        return Optional.ofNullable(pageData).filter(pd -> pd.getTotalElements() > 0).map(pd -> pd.getData().get(0)).orElse(null);
    }

    private static FromDeviceRPCResponseProto.Builder prepareRPCResponseProto(FromDeviceRpcResponse response) {
        FromDeviceRPCResponseProto.Builder builder = FromDeviceRPCResponseProto.newBuilder()
                .setRequestIdMSB(response.getId().getMostSignificantBits())
                .setRequestIdLSB(response.getId().getLeastSignificantBits())
                .setError(response.getError().isPresent() ? response.getError().get().ordinal() : -1);
        response.getResponse().ifPresent(builder::setResponse);
        return builder;
    }

    @Override
    public void onQueuesUpdate(List<Queue> queues) {
        List<QueueUpdateMsg> queueUpdateMsgs = queues.stream()
                .map(queue -> QueueUpdateMsg.newBuilder()
                        .setTenantIdMSB(queue.getTenantId().getId().getMostSignificantBits())
                        .setTenantIdLSB(queue.getTenantId().getId().getLeastSignificantBits())
                        .setQueueIdMSB(queue.getId().getId().getMostSignificantBits())
                        .setQueueIdLSB(queue.getId().getId().getLeastSignificantBits())
                        .setQueueName(queue.getName())
                        .setQueueTopic(queue.getTopic())
                        .setPartitions(queue.getPartitions())
                        .setDuplicateMsgToAllPartitions(queue.isDuplicateMsgToAllPartitions())
                        .build())
                .collect(Collectors.toList());

        ToRuleEngineNotificationMsg ruleEngineMsg = ToRuleEngineNotificationMsg.newBuilder().addAllQueueUpdateMsgs(queueUpdateMsgs).build();
        ToCoreNotificationMsg coreMsg = ToCoreNotificationMsg.newBuilder().addAllQueueUpdateMsgs(queueUpdateMsgs).build();
        ToTransportMsg transportMsg = ToTransportMsg.newBuilder().addAllQueueUpdateMsgs(queueUpdateMsgs).build();
        ToIntegrationExecutorNotificationMsg integrationExecutorMsg = ToIntegrationExecutorNotificationMsg.newBuilder().addAllQueueUpdateMsgs(queueUpdateMsgs).build();
        doSendQueueNotifications(ruleEngineMsg, coreMsg, transportMsg, integrationExecutorMsg);
    }

    @Override
    public void onQueuesDelete(List<Queue> queues) {
        List<QueueDeleteMsg> queueDeleteMsgs = queues.stream()
                .map(queue -> QueueDeleteMsg.newBuilder()
                        .setTenantIdMSB(queue.getTenantId().getId().getMostSignificantBits())
                        .setTenantIdLSB(queue.getTenantId().getId().getLeastSignificantBits())
                        .setQueueIdMSB(queue.getId().getId().getMostSignificantBits())
                        .setQueueIdLSB(queue.getId().getId().getLeastSignificantBits())
                        .setQueueName(queue.getName())
                        .build())
                .collect(Collectors.toList());

        ToRuleEngineNotificationMsg ruleEngineMsg = ToRuleEngineNotificationMsg.newBuilder().addAllQueueDeleteMsgs(queueDeleteMsgs).build();
        ToCoreNotificationMsg coreMsg = ToCoreNotificationMsg.newBuilder().addAllQueueDeleteMsgs(queueDeleteMsgs).build();
        ToTransportMsg transportMsg = ToTransportMsg.newBuilder().addAllQueueDeleteMsgs(queueDeleteMsgs).build();
        ToIntegrationExecutorNotificationMsg integrationExecutorMsg = ToIntegrationExecutorNotificationMsg.newBuilder().addAllQueueDeleteMsgs(queueDeleteMsgs).build();
        doSendQueueNotifications(ruleEngineMsg, coreMsg, transportMsg, integrationExecutorMsg);
    }

    private void doSendQueueNotifications(ToRuleEngineNotificationMsg ruleEngineMsg, ToCoreNotificationMsg coreMsg, ToTransportMsg transportMsg,
                                          ToIntegrationExecutorNotificationMsg integrationExecutorMsg) {
        Set<String> tbRuleEngineServices = partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE);
        Set<String> tbCoreServices = partitionService.getAllServiceIds(ServiceType.TB_CORE);
        Set<String> tbTransportServices = partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT);
        Set<String> tbIntegrationExecutorServices = partitionService.getAllServiceIds(ServiceType.TB_INTEGRATION_EXECUTOR);
        // No need to push notifications twice
        tbTransportServices.removeAll(tbCoreServices);
        tbIntegrationExecutorServices.removeAll(tbCoreServices);
        tbIntegrationExecutorServices.removeAll(tbRuleEngineServices);
        tbCoreServices.removeAll(tbRuleEngineServices);

        for (String ruleEngineServiceId : tbRuleEngineServices) {
            TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, ruleEngineServiceId);
            producerProvider.getRuleEngineNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), ruleEngineMsg), null);
            toRuleEngineNfs.incrementAndGet();
        }
        for (String coreServiceId : tbCoreServices) {
            TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_CORE, coreServiceId);
            producerProvider.getTbCoreNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), coreMsg), null);
            toCoreNfs.incrementAndGet();
        }
        for (String transportServiceId : tbTransportServices) {
            TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, transportServiceId);
            producerProvider.getTransportNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), transportMsg), null);
            toTransportNfs.incrementAndGet();
        }
        for (String integrationExecutorServiceId : tbIntegrationExecutorServices) {
            TopicPartitionInfo tpi = topicService.getNotificationsTopic(ServiceType.TB_INTEGRATION_EXECUTOR, integrationExecutorServiceId);
            producerProvider.getTbIntegrationExecutorNotificationsMsgProducer().send(tpi, new TbProtoQueueMsg<>(UUID.randomUUID(), integrationExecutorMsg), null);
            toIntegrationExecutorNfs.incrementAndGet();
        }
    }

}
