// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.actors.device;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.MoreExecutors;
import jakarta.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.common.util.LinkedHashMapRemoveEldest;
import org.thingsboard.server.actors.ActorSystemContext;
import org.thingsboard.server.actors.TbActorCtx;
import org.thingsboard.server.actors.shared.AbstractContextAwareMsgProcessor;
import org.thingsboard.server.common.data.AttributeScope;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.EdgeUtils;
import org.thingsboard.server.common.data.StringUtils;
import org.thingsboard.server.common.data.edge.EdgeEvent;
import org.thingsboard.server.common.data.edge.EdgeEventActionType;
import org.thingsboard.server.common.data.edge.EdgeEventType;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.EdgeId;
import org.thingsboard.server.common.data.id.RpcId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.kv.AttributeKey;
import org.thingsboard.server.common.data.kv.AttributeKvEntry;
import org.thingsboard.server.common.data.page.PageData;
import org.thingsboard.server.common.data.page.PageDataIterable;
import org.thingsboard.server.common.data.page.PageLink;
import org.thingsboard.server.common.data.relation.EntityRelation;
import org.thingsboard.server.common.data.relation.RelationTypeGroup;
import org.thingsboard.server.common.data.rpc.Rpc;
import org.thingsboard.server.common.data.rpc.RpcError;
import org.thingsboard.server.common.data.rpc.RpcStatus;
import org.thingsboard.server.common.data.rpc.ToDeviceRpcRequestBody;
import org.thingsboard.server.common.data.security.DeviceCredentials;
import org.thingsboard.server.common.data.security.DeviceCredentialsType;
import org.thingsboard.server.common.msg.TbActorMsg;
import org.thingsboard.server.common.msg.TbMsgMetaData;
import org.thingsboard.server.common.msg.edge.EdgeHighPriorityMsg;
import org.thingsboard.server.common.msg.queue.TbCallback;
import org.thingsboard.server.common.msg.rpc.FromDeviceRpcResponse;
import org.thingsboard.server.common.msg.rpc.FromDeviceRpcResponseActorMsg;
import org.thingsboard.server.common.msg.rpc.RemoveRpcActorMsg;
import org.thingsboard.server.common.msg.rpc.RpcPersistResult;
import org.thingsboard.server.common.msg.rpc.RpcPersistResultActorMsg;
import org.thingsboard.server.common.msg.rpc.ToDeviceRpcRequest;
import org.thingsboard.server.common.msg.rpc.ToDeviceRpcRequestActorMsg;
import org.thingsboard.server.common.msg.rule.engine.DeviceAttributesEventNotificationMsg;
import org.thingsboard.server.common.msg.rule.engine.DeviceCredentialsUpdateNotificationMsg;
import org.thingsboard.server.common.msg.rule.engine.DeviceEdgeUpdateMsg;
import org.thingsboard.server.common.msg.rule.engine.DeviceNameOrTypeUpdateMsg;
import org.thingsboard.server.common.msg.timeout.DeviceActorServerSideRpcTimeoutMsg;
import org.thingsboard.server.common.util.KvProtoUtil;
import org.thingsboard.server.gen.transport.TransportProtos.AttributeUpdateNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ClaimDeviceMsg;
import org.thingsboard.server.gen.transport.TransportProtos.DeviceSessionsCacheEntry;
import org.thingsboard.server.gen.transport.TransportProtos.GetAttributeRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.GetAttributeResponseMsg;
import org.thingsboard.server.gen.transport.TransportProtos.SessionCloseNotificationProto;
import org.thingsboard.server.gen.transport.TransportProtos.SessionCloseReason;
import org.thingsboard.server.gen.transport.TransportProtos.SessionEvent;
import org.thingsboard.server.gen.transport.TransportProtos.SessionEventMsg;
import org.thingsboard.server.gen.transport.TransportProtos.SessionInfoProto;
import org.thingsboard.server.gen.transport.TransportProtos.SessionSubscriptionInfoProto;
import org.thingsboard.server.gen.transport.TransportProtos.SessionType;
import org.thingsboard.server.gen.transport.TransportProtos.SubscribeToAttributeUpdatesMsg;
import org.thingsboard.server.gen.transport.TransportProtos.SubscribeToRPCMsg;
import org.thingsboard.server.gen.transport.TransportProtos.SubscriptionInfoProto;
import org.thingsboard.server.gen.transport.TransportProtos.ToDeviceRpcRequestMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToDeviceRpcResponseMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToDeviceRpcResponseStatusMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToTransportMsg;
import org.thingsboard.server.gen.transport.TransportProtos.ToTransportUpdateCredentialsProto;
import org.thingsboard.server.gen.transport.TransportProtos.TransportToDeviceActorMsg;
import org.thingsboard.server.gen.transport.TransportProtos.TsKvProto;
import org.thingsboard.server.gen.transport.TransportProtos.UplinkNotificationMsg;
import org.thingsboard.server.service.rpc.RpcSubmitStrategy;
import org.thingsboard.server.service.state.DefaultDeviceStateService;
import org.thingsboard.server.service.transport.msg.TransportToDeviceActorMsgWrapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.stream.Collectors;

@Slf4j
public class DeviceActorMessageProcessor extends AbstractContextAwareMsgProcessor {

    public static final String LEGACY_UNTRACKED_MESSAGE =
            "This RPC was no longer tracked by the platform after a restart and could not reach a terminal state " +
                    "on its own. It was left stuck in a non-terminal state (SENT or DELIVERED) and has now been " +
                    "closed automatically.";

    private static final JsonNode LEGACY_UNTRACKED_RESPONSE = JacksonUtil.newObjectNode().put("error", LEGACY_UNTRACKED_MESSAGE);

    final TenantId tenantId;
    final DeviceId deviceId;
    final LinkedHashMapRemoveEldest<UUID, SessionInfoMetaData> sessions;
    final Map<UUID, SessionInfo> attributeSubscriptions;
    final Map<UUID, SessionInfo> rpcSubscriptions;
    final Map<Integer, ToDeviceRpcRequestMetadata> toDeviceRpcPendingMap;
    private final boolean rpcSequential;
    private final RpcSubmitStrategy rpcSubmitStrategy;
    private final ScheduledExecutorService scheduler;
    private final boolean closeTransportSessionOnRpcDeliveryTimeout;

    private int rpcSeq = 0;
    private String deviceName;
    private String deviceType;
    private TbMsgMetaData defaultMetaData;
    private EdgeId edgeId;
    private ScheduledFuture<?> awaitRpcResponseFuture;

    DeviceActorMessageProcessor(ActorSystemContext systemContext, TenantId tenantId, DeviceId deviceId) {
        super(systemContext);
        this.tenantId = tenantId;
        this.deviceId = deviceId;
        this.rpcSubmitStrategy = RpcSubmitStrategy.parse(systemContext.getRpcSubmitStrategy());
        this.closeTransportSessionOnRpcDeliveryTimeout = systemContext.isCloseTransportSessionOnRpcDeliveryTimeout();
        this.rpcSequential = !rpcSubmitStrategy.equals(RpcSubmitStrategy.BURST);
        this.attributeSubscriptions = new HashMap<>();
        this.rpcSubscriptions = new HashMap<>();
        this.toDeviceRpcPendingMap = new LinkedHashMap<>();
        this.sessions = new LinkedHashMapRemoveEldest<>(systemContext.getMaxConcurrentSessionsPerDevice(), this::notifyTransportAboutClosedSessionMaxSessionsLimit);
        this.scheduler = systemContext.getScheduler();
        if (initAttributes()) {
            restoreSessions();
        }
    }

    boolean initAttributes() {
        Device device = systemContext.getDeviceService().findDeviceById(tenantId, deviceId);
        if (device != null) {
            this.deviceName = device.getName();
            this.deviceType = device.getType();
            this.defaultMetaData = new TbMsgMetaData();
            this.defaultMetaData.putValue("deviceName", deviceName);
            this.defaultMetaData.putValue("deviceType", deviceType);
            if (systemContext.isEdgesEnabled()) {
                this.edgeId = Optional.ofNullable(findRelatedEdgeIdByToAndType()).orElseGet(this::findRelatedEdgeIdByEntityId);
            }
            return true;
        } else {
            return false;
        }
    }

    private EdgeId findRelatedEdgeIdByToAndType() {
        List<EntityRelation> result =
                systemContext.getRelationService().findByToAndType(tenantId, deviceId, EntityRelation.EDGE_TYPE, RelationTypeGroup.COMMON);
        if (result != null && !result.isEmpty()) {
            EntityRelation relationToEdge = result.get(0);
            if (relationToEdge.getFrom() != null && relationToEdge.getFrom().getId() != null) {
                log.trace("[{}][{}] found edge [{}] for device", tenantId, deviceId, relationToEdge.getFrom().getId());
                return new EdgeId(relationToEdge.getFrom().getId());
            } else {
                log.trace("[{}][{}] edge relation is empty {}", tenantId, deviceId, relationToEdge);
            }
        } else {
            log.trace("[{}][{}] device doesn't have any related edge", tenantId, deviceId);
        }
        return null;
    }

    private EdgeId findRelatedEdgeIdByEntityId() {
        PageData<EdgeId> pageData = systemContext.getEdgeService().findRelatedEdgeIdsByEntityId(tenantId, deviceId, new PageLink(1));
        return Optional.ofNullable(pageData).filter(pd -> pd.getTotalElements() > 0).map(pd -> pd.getData().get(0)).orElse(null);
    }

    void processRpcRequest(TbActorCtx context, ToDeviceRpcRequestActorMsg msg) {
        ToDeviceRpcRequest request = msg.getMsg();
        UUID rpcId = request.getId();
        log.debug("[{}][{}] Received RPC request to process ...", deviceId, rpcId);
        int requestId = rpcSeq++;

        long createdTime = System.currentTimeMillis();
        boolean expired = request.getExpirationTime() <= createdTime;
        if (expired) {
            log.debug("[{}][{}] Ignoring message due to exp time reached, {}", deviceId, rpcId, request.getExpirationTime());
        }

        if (request.isPersisted()) {
            // Registering on this thread fixes arrival order before any flush can complete. The send and the
            // rpcId reply wait for processRpcPersistResult.
            createRpcIfAbsent(context, request, expired ? RpcStatus.EXPIRED : RpcStatus.QUEUED, createdTime, requestId);
            if (!expired) {
                registerPendingRpcRequest(context, requestId, ToDeviceRpcRequestMetadata.awaitingPersist(msg, createdTime));
            }
            return;
        }

        if (expired) {
            return;
        }

        // Non-persistent RPC keeps its single arrival turn: the gate below stays correct because the entry is
        // registered only after the send decision.
        ToDeviceRpcRequestMsg rpcRequest = createToDeviceRpcRequestMsg(request, requestId);
        boolean sent = false;
        if (shouldSendToEdge()) {
            trySendToEdge(request, requestId);
        } else if (isSendNewRpcAvailable()) {
            sent = sendToSubscriptions(rpcRequest, rpcId, requestId);
        }

        if (request.isOneway() && sent) {
            log.debug("[{}] RPC command response sent [{}][{}]!", deviceId, rpcId, requestId);
            systemContext.getTbCoreDeviceRpcService().processRpcResponseFromDeviceActor(new FromDeviceRpcResponse(rpcId, null, null));
        } else {
            registerPendingRpcRequest(context, requestId, ToDeviceRpcRequestMetadata.arrived(msg, createdTime, sent));
        }
        String rpcSent = sent ? "sent!" : "NOT sent!";
        log.debug("[{}][{}][{}] RPC request is {}", deviceId, rpcId, requestId, rpcSent);
    }

    void processRpcPersistResult(RpcPersistResultActorMsg msg) {
        UUID rpcId = msg.getRpcId();
        int requestId = msg.getRequestId();
        RpcPersistResult result = msg.getResult();
        log.debug("[{}][{}][{}] Received RPC persist result [{}]", deviceId, rpcId, requestId, result);

        ToDeviceRpcRequestMetadata md = toDeviceRpcPendingMap.get(requestId);
        if (md == null) {
            if (RpcPersistResult.FAILED == result) {
                // Nothing was written, so there is no row for the caller to read: replying the id would hand
                // back one that 404s. Let it surface an error via DefaultTbCoreDeviceRpcService instead.
                log.debug("[{}][{}][{}] RPC create did not persist and nothing is pending - not replying the rpcId",
                        deviceId, rpcId, requestId);
                return;
            }
            // Expired at arrival, or already completed. Not gated on INSERTED vs DUPLICATE: the reply carries
            // only the id, and completion is remove-once - so the caller can read the row instead of waiting
            // for a timeout.
            sendRpcIdResponse(rpcId);
            return;
        }
        if (RpcPersistResult.FAILED == result) {
            // No durable row: no send, and no rpcId to read. The caller times out via DefaultTbCoreDeviceRpcService.
            log.debug("[{}][{}][{}] RPC create did not persist - skipping device send", deviceId, rpcId, requestId);
            releasePendingRpc(rpcId, requestId, "RPC create failed to persist!");
            return;
        }
        if (RpcPersistResult.DUPLICATE == result) {
            // The existing row owns delivery - via its live pending entry, or via the reload on actor init.
            // Re-sending here would execute the command twice on the device.
            log.debug("[{}][{}][{}] Duplicate persistent RPC delivery - skipping device send and pending registration",
                    deviceId, rpcId, requestId);
            releasePendingRpc(rpcId, requestId, "Duplicate persistent RPC!");
            sendRpcIdResponse(rpcId);
            return;
        }

        md.setPersisted(true);
        sendRpcIdResponse(rpcId);

        ToDeviceRpcRequest request = md.getMsg().getMsg();
        if (shouldSendToEdge()) {
            trySendToEdge(request, requestId);
            return;
        }
        if (rpcSequential && mustWaitItsTurn(requestId)) {
            log.debug("[{}][{}][{}] RPC is durable but not its turn in the sequential queue - deferring send",
                    deviceId, rpcId, requestId);
            return;
        }
        md.setSent(sendToSubscriptions(createToDeviceRpcRequestMsg(request, requestId), rpcId, requestId));
        log.debug("[{}][{}][{}] RPC request is {}", deviceId, rpcId, requestId, md.isSent() ? "sent!" : "NOT sent!");
    }

    private boolean sendToSubscriptions(ToDeviceRpcRequestMsg rpcRequest, UUID rpcId, int requestId) {
        boolean sent = !rpcSubscriptions.isEmpty();
        Set<UUID> syncSessionSet = new HashSet<>();
        rpcSubscriptions.forEach((sessionId, sessionInfo) -> {
            log.debug("[{}][{}][{}][{}] send RPC request to transport ...", deviceId, sessionId, rpcId, requestId);
            sendToTransport(rpcRequest, sessionId, sessionInfo.getNodeId());
            if (SessionType.SYNC == sessionInfo.getType()) {
                syncSessionSet.add(sessionId);
            }
        });
        log.trace("Rpc syncSessionSet [{}] subscription after sent [{}]", syncSessionSet, rpcSubscriptions);
        syncSessionSet.forEach(rpcSubscriptions::remove);
        return sent;
    }

    // prefer a direct RPC-subscribed session (device fell back to the server) over the edge queue
    private boolean shouldSendToEdge() {
        return systemContext.isEdgesEnabled() && edgeId != null && rpcSubscriptions.isEmpty();
    }

    private void trySendToEdge(ToDeviceRpcRequest request, int requestId) {
        UUID rpcId = request.getId();
        log.debug("[{}][{}] device is related to edge: [{}]. Saving RPC request: [{}][{}] to edge queue", tenantId, deviceId, edgeId.getId(), rpcId, requestId);
        try {
            if (systemContext.getEdgeService().isEdgeActiveAsync(tenantId, edgeId, DefaultDeviceStateService.ACTIVITY_STATE).get()) {
                saveRpcRequestToEdgeQueue(request, requestId);
            } else {
                log.error("[{}][{}][{}] Failed to save RPC request to edge queue {}. The Edge is currently offline or unreachable", tenantId, deviceId, edgeId.getId(), request);
            }
        } catch (InterruptedException | ExecutionException e) {
            log.error("[{}][{}][{}] Failed to save RPC request to edge queue {}", tenantId, deviceId, edgeId.getId(), request, e);
        }
    }

    // A create that failed or turned out to be a duplicate still occupied its place in the pending map from
    // arrival. Dropping it without advancing would stall every later command for this device until expiry.
    private void releasePendingRpc(UUID rpcId, int requestId, String reason) {
        toDeviceRpcPendingMap.remove(requestId);
        sendNextPendingRequest(rpcId, requestId, reason);
    }

    private boolean isSendNewRpcAvailable() {
        return switch (rpcSubmitStrategy) {
            case SEQUENTIAL_ON_ACK_FROM_DEVICE -> toDeviceRpcPendingMap.values().stream().filter(DeviceActorMessageProcessor::undelivered).findAny().isEmpty();
            case SEQUENTIAL_ON_RESPONSE_FROM_DEVICE -> toDeviceRpcPendingMap.isEmpty();
            default -> true;
        };
    }

    private static boolean undelivered(ToDeviceRpcRequestMetadata md) {
        return !md.isDelivered();
    }

    // Skipping an entry whose insert has not confirmed is safe here: its own persist result will send it. Sending
    // it now would put the command on the wire before its row is durable, and then send it a second time.
    private boolean sendable(Map.Entry<Integer, ToDeviceRpcRequestMetadata> entry) {
        return undelivered(entry.getValue()) && entry.getValue().isPersisted();
    }

    private void createRpcIfAbsent(TbActorCtx context, ToDeviceRpcRequest request, RpcStatus status, long createdTime, int requestId) {
        UUID rpcId = request.getId();
        Rpc rpc = buildRpc(request, status, null, createdTime, requestId);
        // Self-tell through the captured ctx, as scheduleMsgWithDelay does for this RPC's expiry timeout. If the
        // actor is evicted first the tell is dropped, but the row is durable, so init() reloads and sends it.
        systemContext.getTbRpcService().createIfAbsent(tenantId, rpc, result ->
                context.tellWithHighPriority(new RpcPersistResultActorMsg(rpcId, requestId, result)));
    }

    private void sendRpcIdResponse(UUID rpcId) {
        ObjectNode response = JacksonUtil.newObjectNode();
        response.put("rpcId", rpcId.toString());
        systemContext.getTbCoreDeviceRpcService().processRpcResponseFromDeviceActor(
                new FromDeviceRpcResponse(rpcId, JacksonUtil.toString(response), null));
    }

    private Rpc buildRpc(ToDeviceRpcRequest request, RpcStatus status, JsonNode response, long createdTime, int requestId) {
        Rpc rpc = new Rpc(new RpcId(request.getId()));
        rpc.setCreatedTime(createdTime);
        rpc.setTenantId(tenantId);
        rpc.setDeviceId(deviceId);
        rpc.setExpirationTime(request.getExpirationTime());
        rpc.setRequest(JacksonUtil.valueToTree(request));
        rpc.setResponse(response);
        rpc.setStatus(status);
        rpc.setAdditionalInfo(getAdditionalInfo(request));
        rpc.setRequestId(requestId);
        rpc.setOneway(request.isOneway());
        return rpc;
    }

    private JsonNode getAdditionalInfo(ToDeviceRpcRequest request) {
        try {
            return JacksonUtil.toJsonNode(request.getAdditionalInfo());
        } catch (IllegalArgumentException e) {
            log.debug("Failed to parse additional info [{}]", request.getAdditionalInfo());
            return JacksonUtil.valueToTree(request.getAdditionalInfo());
        }
    }

    private ToDeviceRpcRequestMsg createToDeviceRpcRequestMsg(ToDeviceRpcRequest request, int requestId) {
        ToDeviceRpcRequestBody body = request.getBody();
        return ToDeviceRpcRequestMsg.newBuilder()
                .setRequestId(requestId)
                .setMethodName(body.getMethod())
                .setParams(body.getParams())
                .setExpirationTime(request.getExpirationTime())
                .setRequestIdMSB(request.getId().getMostSignificantBits())
                .setRequestIdLSB(request.getId().getLeastSignificantBits())
                .setOneway(request.isOneway())
                .setPersisted(request.isPersisted())
                .build();
    }

    private List<Rpc> loadInFlightRpcs() {
        List<Rpc> inFlight = new ArrayList<>();
        new PageDataIterable<>(link -> systemContext.getTbRpcService()
                .findInFlightForReload(tenantId, deviceId, link), 1024)
                .forEach(inFlight::add);
        inFlight.sort(Comparator.comparingLong(Rpc::getCreatedTime)
                .thenComparing(Rpc::getRequestId, Comparator.nullsLast(Comparator.naturalOrder())));
        return inFlight;
    }

    private void closeRow(Rpc rpc, RpcStatus status) {
        rpc.setStatus(status);
        systemContext.getTbRpcService().update(tenantId, rpc);
    }

    private void closeRow(Rpc rpc, RpcStatus status, JsonNode response) {
        rpc.setStatus(status);
        rpc.setResponse(response);
        systemContext.getTbRpcService().update(tenantId, rpc);
    }

    private void restorePendingRpc(TbActorCtx ctx, Rpc rpc) {
        ToDeviceRpcRequest msg = JacksonUtil.convertValue(rpc.getRequest(), ToDeviceRpcRequest.class);
        if (msg == null) {
            log.error("[{}] Failed to restore RPC request [{}]", deviceId, rpc.getId());
            return;
        }
        RpcStatus status = rpc.getStatus();
        rpc.setOneway(msg.isOneway()); // authoritative request flag; the reloaded column may be NULL for legacy rows
        if (msg.isOneway() && status == RpcStatus.DELIVERED) {
            return;
        }
        // TODO(cleanup, post-4.2.2.4): transitional back-compat for rows created before request_id existed.
        // This SENT/DELIVERED close-guard and the QUEUED fresh-id fallback below go dead once no rpc row has
        // request_id IS NULL (all cores upgraded AND every device with a legacy in-flight row reconnected once —
        // this guard / the 4.2.2.4 migration drain them). Safe to delete in a later release; consider making
        // rpc.request_id NOT NULL then. (The msg == null guard above is permanent.)
        if (rpc.getRequestId() == null && (status == RpcStatus.SENT || status == RpcStatus.DELIVERED)) {
            closeRow(rpc, rpc.getExpirationTime() < System.currentTimeMillis() ? RpcStatus.EXPIRED : RpcStatus.FAILED,
                    LEGACY_UNTRACKED_RESPONSE);
            return;
        }
        if (rpc.getExpirationTime() <= System.currentTimeMillis()) {
            closeRow(rpc, RpcStatus.EXPIRED);
            return;
        }
        Integer persistedId = rpc.getRequestId();
        int requestId = persistedId != null ? persistedId : rpcSeq++;
        ToDeviceRpcRequestActorMsg actorMsg = new ToDeviceRpcRequestActorMsg(systemContext.getServiceId(), msg);
        registerPendingRpcRequest(ctx, requestId, ToDeviceRpcRequestMetadata.restored(actorMsg, rpc.getCreatedTime(), status));
    }

    void processRpcResponsesFromEdge(FromDeviceRpcResponseActorMsg responseMsg) {
        log.debug("[{}] Processing RPC command response from edge session", deviceId);
        ToDeviceRpcRequestMetadata requestMd = toDeviceRpcPendingMap.remove(responseMsg.getRequestId());
        boolean success = requestMd != null;
        if (success) {
            systemContext.getTbCoreDeviceRpcService().processRpcResponseFromDeviceActor(responseMsg.getMsg());
        } else {
            log.debug("[{}] RPC command response [{}] is stale!", deviceId, responseMsg.getRequestId());
        }
    }

    void processRemoveRpc(RemoveRpcActorMsg msg) {
        UUID rpcId = msg.getRequestId();
        log.debug("[{}][{}] Received remove RPC request ...", deviceId, rpcId);
        Map.Entry<Integer, ToDeviceRpcRequestMetadata> entry = null;
        for (Map.Entry<Integer, ToDeviceRpcRequestMetadata> e : toDeviceRpcPendingMap.entrySet()) {
            if (e.getValue().getMsg().getMsg().getId().equals(rpcId)) {
                entry = e;
                break;
            }
        }

        if (entry != null) {
            Integer requestId = entry.getKey();
            if (entry.getValue().isDelivered()) {
                toDeviceRpcPendingMap.remove(requestId);
                if (rpcSubmitStrategy.equals(RpcSubmitStrategy.SEQUENTIAL_ON_RESPONSE_FROM_DEVICE)) {
                    clearAwaitRpcResponseScheduler();
                    sendNextPendingRequest(rpcId, requestId, "Removed pending RPC!");
                }
            } else {
                Optional<Map.Entry<Integer, ToDeviceRpcRequestMetadata>> firstRpc = getFirstRpc();
                if (firstRpc.isPresent() && requestId.equals(firstRpc.get().getKey())) {
                    toDeviceRpcPendingMap.remove(requestId);
                    sendNextPendingRequest(rpcId, requestId, "Removed pending RPC!");
                } else {
                    toDeviceRpcPendingMap.remove(requestId);
                }
            }
        }
    }

    /** The one place that turns an expiration time into a delay; every other site only compares timestamps. */
    private void registerPendingRpcRequest(TbActorCtx context, int requestId, ToDeviceRpcRequestMetadata md) {
        ToDeviceRpcRequest request = md.getMsg().getMsg();
        UUID rpcId = request.getId();
        log.debug("[{}][{}][{}] Registering pending RPC request...", deviceId, rpcId, requestId);
        if (toDeviceRpcPendingMap.put(requestId, md) != null) {
            log.warn("[{}][{}][{}] Pending RPC map collision — previous entry was overwritten", deviceId, rpcId, requestId);
        }
        long timeout = request.getExpirationTime() - System.currentTimeMillis();
        DeviceActorServerSideRpcTimeoutMsg timeoutMsg = new DeviceActorServerSideRpcTimeoutMsg(requestId, timeout);
        scheduleMsgWithDelay(context, timeoutMsg, timeoutMsg.getTimeout());
    }

    void processServerSideRpcTimeout(DeviceActorServerSideRpcTimeoutMsg msg) {
        Integer requestId = msg.getId();
        var requestMd = toDeviceRpcPendingMap.remove(requestId);
        if (requestMd != null) {
            var toDeviceRpcRequest = requestMd.getMsg().getMsg();
            UUID rpcId = toDeviceRpcRequest.getId();
            log.debug("[{}][{}][{}] RPC request timeout detected!", deviceId, rpcId, requestId);
            if (toDeviceRpcRequest.isPersisted()) {
                systemContext.getTbRpcService().update(tenantId, buildRpc(toDeviceRpcRequest, RpcStatus.EXPIRED, null, requestMd.getCreatedTime(), requestId));
            }
            systemContext.getTbCoreDeviceRpcService().processRpcResponseFromDeviceActor(new FromDeviceRpcResponse(rpcId,
                    null, requestMd.isSent() ? RpcError.TIMEOUT : RpcError.NO_ACTIVE_CONNECTION));
            if (!requestMd.isDelivered()) {
                sendNextPendingRequest(rpcId, requestId, "Pending RPC timeout detected!");
                return;
            }
            if (rpcSubmitStrategy.equals(RpcSubmitStrategy.SEQUENTIAL_ON_RESPONSE_FROM_DEVICE)) {
                clearAwaitRpcResponseScheduler();
                sendNextPendingRequest(rpcId, requestId, "Pending RPC timeout detected!");
            }
        }
    }

    void sendPendingRequests(UUID sessionId, String nodeId) {
        SessionType sessionType = getSessionType(sessionId);
        if (!toDeviceRpcPendingMap.isEmpty()) {
            log.debug("[{}] Pushing {} pending RPC messages to session: [{}]", deviceId, sessionId, toDeviceRpcPendingMap.size());
            if (sessionType == SessionType.SYNC) {
                log.debug("[{}] Cleanup sync RPC session [{}]", deviceId, sessionId);
                rpcSubscriptions.remove(sessionId);
            }
        } else {
            log.debug("[{}] No pending RPC messages for session: [{}]", deviceId, sessionId);
        }
        Set<Integer> sentOneWayIds = new HashSet<>();

        if (rpcSequential) {
            getFirstRpc().ifPresent(processPendingRpc(sessionId, nodeId, sentOneWayIds));
        } else if (sessionType == SessionType.ASYNC) {
            toDeviceRpcPendingMap.entrySet().stream()
                    .filter(this::sendable)
                    .forEach(processPendingRpc(sessionId, nodeId, sentOneWayIds));
        } else {
            toDeviceRpcPendingMap.entrySet().stream()
                    .filter(this::sendable)
                    .findFirst().ifPresent(processPendingRpc(sessionId, nodeId, sentOneWayIds));
        }

        sentOneWayIds.stream().filter(id -> !toDeviceRpcPendingMap.get(id).getMsg().getMsg().isPersisted()).forEach(toDeviceRpcPendingMap::remove);
    }

    /**
     * The entry the current submit strategy treats as first in line, before any send filtering. The strategies
     * differ here in exactly one way: SEQUENTIAL_ON_RESPONSE_FROM_DEVICE keeps a delivered entry first, because
     * it still owes a response, while the others step over it. They differ in other respects elsewhere - see
     * {@link #isSendNewRpcAvailable()} and the response, status and timeout handlers.
     * <p>
     * Neither branch filters on write confirmation, and that is deliberate: an entry whose insert has not
     * confirmed must hold up the ones behind it. Step over it and a later command whose insert flushed first
     * would reach the device first.
     */
    private Optional<Map.Entry<Integer, ToDeviceRpcRequestMetadata>> findFirstPending() {
        return rpcSubmitStrategy.equals(RpcSubmitStrategy.SEQUENTIAL_ON_RESPONSE_FROM_DEVICE)
                ? toDeviceRpcPendingMap.entrySet().stream().findFirst()
                : toDeviceRpcPendingMap.entrySet().stream().filter(e -> undelivered(e.getValue())).findFirst();
    }

    private Optional<Map.Entry<Integer, ToDeviceRpcRequestMetadata>> getFirstRpc() {
        Optional<Map.Entry<Integer, ToDeviceRpcRequestMetadata>> first = findFirstPending();
        // A delivered entry owes a response, not another send. Only SEQUENTIAL_ON_RESPONSE_FROM_DEVICE can see
        // one here - findFirstPending() steps over delivered entries for the other strategies.
        first.filter(e -> e.getValue().isDelivered()).ifPresent(this::awaitResponseFromDevice);
        return first.filter(this::sendable);
    }

    /** Starts the response deadline for a delivered entry, unless one is already running. */
    private void awaitResponseFromDevice(Map.Entry<Integer, ToDeviceRpcRequestMetadata> pending) {
        if (awaitRpcResponseFuture == null || awaitRpcResponseFuture.isCancelled()) {
            awaitRpcResponseFuture = scheduleAwaitRpcResponseFuture(pending.getValue().getMsg().getMsg().getId(), pending.getKey());
        }
    }

    /** Whether something ahead of {@code requestId} still holds the sequential queue, so it cannot go out yet. */
    private boolean mustWaitItsTurn(int requestId) {
        return findFirstPending()
                .filter(e -> e.getKey() == requestId)
                .filter(this::sendable)
                .isEmpty();
    }

    private void sendNextPendingRequest(UUID rpcId, int requestId, String logMessage) {
        log.debug("[{}][{}][{}] {} Going to send next pending request ...", deviceId, rpcId, requestId, logMessage);
        if (rpcSequential) {
            rpcSubscriptions.forEach((id, s) -> sendPendingRequests(id, s.getNodeId()));
        }
    }

    private Consumer<Map.Entry<Integer, ToDeviceRpcRequestMetadata>> processPendingRpc(UUID sessionId, String nodeId, Set<Integer> sentOneWayIds) {
        return entry -> {
            ToDeviceRpcRequest request = entry.getValue().getMsg().getMsg();
            Integer requestId = entry.getKey();
            UUID rpcId = request.getId();
            if (request.isOneway() && !rpcSequential) {
                sentOneWayIds.add(requestId);
                systemContext.getTbCoreDeviceRpcService().processRpcResponseFromDeviceActor(new FromDeviceRpcResponse(rpcId, null, null));
            }
            ToDeviceRpcRequestMsg rpcRequest = createToDeviceRpcRequestMsg(request, requestId);
            log.debug("[{}][{}][{}][{}] Send pending RPC request to transport ...", deviceId, sessionId, rpcId, requestId);
            sendToTransport(rpcRequest, sessionId, nodeId);
        };
    }

    void process(TransportToDeviceActorMsgWrapper wrapper) {
        TransportToDeviceActorMsg msg = wrapper.getMsg();
        TbCallback callback = wrapper.getCallback();
        var sessionInfo = msg.getSessionInfo();

        if (msg.hasSessionEvent()) {
            processSessionStateMsgs(sessionInfo, msg.getSessionEvent());
        }
        if (msg.hasSubscribeToAttributes()) {
            processSubscriptionCommands(sessionInfo, msg.getSubscribeToAttributes());
        }
        if (msg.hasSubscribeToRPC()) {
            processSubscriptionCommands(sessionInfo, msg.getSubscribeToRPC());
        }
        if (msg.hasSendPendingRPC()) {
            sendPendingRequests(getSessionId(sessionInfo), sessionInfo.getNodeId());
        }
        if (msg.hasGetAttributes()) {
            handleGetAttributesRequest(sessionInfo, msg.getGetAttributes());
        }
        if (msg.hasToDeviceRPCCallResponse()) {
            processRpcResponses(sessionInfo, msg.getToDeviceRPCCallResponse());
        }
        if (msg.hasSubscriptionInfo()) {
            handleSessionActivity(sessionInfo, msg.getSubscriptionInfo());
        }
        if (msg.hasClaimDevice()) {
            handleClaimDeviceMsg(sessionInfo, msg.getClaimDevice());
        }
        if (msg.hasRpcResponseStatusMsg()) {
            processRpcResponseStatus(sessionInfo, msg.getRpcResponseStatusMsg());
        }
        if (msg.hasUplinkNotificationMsg()) {
            processUplinkNotificationMsg(sessionInfo, msg.getUplinkNotificationMsg());
        }
        callback.onSuccess();
    }

    private void processUplinkNotificationMsg(SessionInfoProto sessionInfo, UplinkNotificationMsg uplinkNotificationMsg) {
        String nodeId = sessionInfo.getNodeId();
        sessions.entrySet().stream()
                .filter(kv -> kv.getValue().getSessionInfo().getNodeId().equals(nodeId) && (kv.getValue().isSubscribedToAttributes() || kv.getValue().isSubscribedToRPC()))
                .forEach(kv -> {
                    ToTransportMsg msg = ToTransportMsg.newBuilder()
                            .setSessionIdMSB(kv.getKey().getMostSignificantBits())
                            .setSessionIdLSB(kv.getKey().getLeastSignificantBits())
                            .setUplinkNotificationMsg(uplinkNotificationMsg)
                            .build();
                    systemContext.getTbCoreToTransportService().process(kv.getValue().getSessionInfo().getNodeId(), msg);
                });
    }

    private void handleClaimDeviceMsg(SessionInfoProto sessionInfo, ClaimDeviceMsg msg) {
        UUID sessionId = getSessionId(sessionInfo);
        DeviceId deviceId = new DeviceId(new UUID(msg.getDeviceIdMSB(), msg.getDeviceIdLSB()));
        ListenableFuture<Void> registrationFuture = systemContext.getClaimDevicesService()
                .registerClaimingInfo(tenantId, deviceId, msg.getSecretKey(), msg.getDurationMs());
        Futures.addCallback(registrationFuture, new FutureCallback<>() {
            @Override
            public void onSuccess(Void result) {
                log.debug("[{}][{}] Successfully processed register claiming info request!", sessionId, deviceId);
            }

            @Override
            public void onFailure(Throwable t) {
                log.error("[{}][{}] Failed to process register claiming info request due to: ", sessionId, deviceId, t);
            }
        }, MoreExecutors.directExecutor());
    }

    private void reportSessionOpen() {
        systemContext.getDeviceStateService().onDeviceConnect(tenantId, deviceId);
    }

    private void reportSessionClose() {
        systemContext.getDeviceStateService().onDeviceDisconnect(tenantId, deviceId);
    }

    private void handleGetAttributesRequest(SessionInfoProto sessionInfo, GetAttributeRequestMsg request) {
        int requestId = request.getRequestId();
        if (request.getOnlyShared()) {
            Futures.addCallback(findAllAttributesByScope(AttributeScope.SHARED_SCOPE), new FutureCallback<>() {
                @Override
                public void onSuccess(@Nullable List<AttributeKvEntry> result) {
                    sendToTransport(GetAttributeResponseMsg.newBuilder()
                            .setRequestId(requestId)
                            .setSharedStateMsg(true)
                            .addAllSharedAttributeList(KvProtoUtil.attrToTsKvProtos(result))
                            .build(), sessionInfo);
                }

                @Override
                public void onFailure(Throwable t) {
                    GetAttributeResponseMsg responseMsg = GetAttributeResponseMsg.newBuilder()
                            .setError(t.getMessage())
                            .setSharedStateMsg(true)
                            .build();
                    sendToTransport(responseMsg, sessionInfo);
                }
            }, MoreExecutors.directExecutor());
        } else {
            Futures.addCallback(getAttributesKvEntries(request), new FutureCallback<>() {
                @Override
                public void onSuccess(ClientSharedAttributes result) {
                    GetAttributeResponseMsg.Builder builder = GetAttributeResponseMsg.newBuilder()
                            .setRequestId(requestId)
                            .addAllClientAttributeList(KvProtoUtil.attrToTsKvProtos(result.client()))
                            .addAllSharedAttributeList(KvProtoUtil.attrToTsKvProtos(result.shared()));
                    // legacy gateway value/values response relies on the deprecated isMultipleAttributesRequest flag
                    if (!request.getSeparateScopesResponse()) {
                        builder.setIsMultipleAttributesRequest(
                                request.getSharedAttributeNamesCount() + request.getClientAttributeNamesCount() > 1);
                    } else {
                        builder.setSeparateScopesResponse(true);
                    }
                    sendToTransport(builder.build(), sessionInfo);
                }

                @Override
                public void onFailure(Throwable t) {
                    GetAttributeResponseMsg responseMsg = GetAttributeResponseMsg.newBuilder()
                            .setError(t.getMessage())
                            .build();
                    sendToTransport(responseMsg, sessionInfo);
                }
            }, MoreExecutors.directExecutor());
        }
    }

    private record ClientSharedAttributes(List<AttributeKvEntry> client, List<AttributeKvEntry> shared) {}

    private ListenableFuture<ClientSharedAttributes> getAttributesKvEntries(GetAttributeRequestMsg request) {
        boolean clientAll = request.getAllClientAttributes();
        boolean sharedAll = request.getAllSharedAttributes();
        List<String> clientNames = request.getClientAttributeNamesList();
        List<String> sharedNames = request.getSharedAttributeNamesList();

        // backward-compat: an empty request (no scope signalled at all) fetches everything from both scopes
        boolean fetchAll = !clientAll && !sharedAll && clientNames.isEmpty() && sharedNames.isEmpty();

        ListenableFuture<List<AttributeKvEntry>> clientFuture = resolveScopeFuture(clientAll || fetchAll, clientNames, AttributeScope.CLIENT_SCOPE);
        ListenableFuture<List<AttributeKvEntry>> sharedFuture = resolveScopeFuture(sharedAll || fetchAll, sharedNames, AttributeScope.SHARED_SCOPE);

        return Futures.whenAllSucceed(clientFuture, sharedFuture)
                .call(() -> new ClientSharedAttributes(Futures.getDone(clientFuture), Futures.getDone(sharedFuture)),
                        MoreExecutors.directExecutor());
    }

    // "all <scope>" wins over a specific key list for the same scope; no signal => empty result.
    // Same precedence as JsonConverter.applyScope (the request-build side); keep the two in sync.
    private ListenableFuture<List<AttributeKvEntry>> resolveScopeFuture(boolean all, List<String> names, AttributeScope scope) {
        if (all) {
            return findAllAttributesByScope(scope);
        } else if (!names.isEmpty()) {
            return findAttributesByScope(new HashSet<>(names), scope);
        } else {
            return Futures.immediateFuture(Collections.emptyList());
        }
    }

    private ListenableFuture<List<AttributeKvEntry>> findAllAttributesByScope(AttributeScope scope) {
        return systemContext.getAttributesService().findAll(tenantId, deviceId, scope);
    }

    private ListenableFuture<List<AttributeKvEntry>> findAttributesByScope(Set<String> attributesSet, AttributeScope scope) {
        return systemContext.getAttributesService().find(tenantId, deviceId, scope, attributesSet);
    }

    private SessionType getSessionType(UUID sessionId) {
        return sessions.containsKey(sessionId) ? SessionType.ASYNC : SessionType.SYNC;
    }

    void processAttributesUpdate(DeviceAttributesEventNotificationMsg msg) {
        if (!attributeSubscriptions.isEmpty()) {
            boolean hasNotificationData = false;
            AttributeUpdateNotificationMsg.Builder notification = AttributeUpdateNotificationMsg.newBuilder();
            if (msg.isDeleted()) {
                List<String> sharedKeys = msg.getDeletedKeys().stream()
                        .filter(key -> DataConstants.SHARED_SCOPE.equals(key.getScope()))
                        .map(AttributeKey::getAttributeKey)
                        .collect(Collectors.toList());
                if (!sharedKeys.isEmpty()) {
                    notification.addAllSharedDeleted(sharedKeys);
                    hasNotificationData = true;
                }
            } else {
                if (DataConstants.SHARED_SCOPE.equals(msg.getScope())) {
                    List<AttributeKvEntry> attributes = new ArrayList<>(msg.getValues());
                    if (!attributes.isEmpty()) {
                        List<TsKvProto> sharedUpdated = msg.getValues().stream().map(t -> KvProtoUtil.toTsKvProto(t.getLastUpdateTs(), t))
                                .collect(Collectors.toList());
                        if (!sharedUpdated.isEmpty()) {
                            notification.addAllSharedUpdated(sharedUpdated);
                            hasNotificationData = true;
                        }
                    } else {
                        log.debug("[{}] No public shared side attributes changed!", deviceId);
                    }
                }
            }
            if (hasNotificationData) {
                AttributeUpdateNotificationMsg finalNotification = notification.build();
                attributeSubscriptions.forEach((key, value) -> sendToTransport(finalNotification, key, value.getNodeId()));
            }
        } else {
            log.debug("[{}] No registered attributes subscriptions to process!", deviceId);
        }
    }

    void processRpcResponses(SessionInfoProto sessionInfo, ToDeviceRpcResponseMsg responseMsg) {
        UUID sessionId = getSessionId(sessionInfo);
        log.debug("[{}][{}] Processing RPC command response: {}", deviceId, sessionId, responseMsg);
        int requestId = responseMsg.getRequestId();
        ToDeviceRpcRequestMetadata requestMd = toDeviceRpcPendingMap.remove(requestId);
        boolean success = requestMd != null;
        if (success) {
            ToDeviceRpcRequest toDeviceRequestMsg = requestMd.getMsg().getMsg();
            UUID rpcId = toDeviceRequestMsg.getId();
            boolean delivered = requestMd.isDelivered();
            boolean hasError = StringUtils.isNotEmpty(responseMsg.getError());
            try {
                String payload = hasError ? responseMsg.getError() : responseMsg.getPayload();
                systemContext.getTbCoreDeviceRpcService().processRpcResponseFromDeviceActor(
                        new FromDeviceRpcResponse(rpcId, payload, null));
                if (toDeviceRequestMsg.isPersisted()) {
                    RpcStatus status = hasError ? RpcStatus.FAILED : RpcStatus.SUCCESSFUL;
                    JsonNode response;
                    try {
                        response = JacksonUtil.toJsonNode(payload);
                    } catch (IllegalArgumentException e) {
                        response = JacksonUtil.newObjectNode().put("error", payload);
                    }
                    systemContext.getTbRpcService().update(tenantId, buildRpc(toDeviceRequestMsg, status, response, requestMd.getCreatedTime(), requestId));
                }
            } finally {
                if (rpcSubmitStrategy.equals(RpcSubmitStrategy.SEQUENTIAL_ON_RESPONSE_FROM_DEVICE)) {
                    clearAwaitRpcResponseScheduler();
                    String errorResponse = hasError ? "error response" : "response";
                    String rpcState = delivered ? "" : "undelivered ";
                    sendNextPendingRequest(rpcId, requestId, String.format("Received %s for %sRPC!", errorResponse, rpcState));
                } else if (!delivered) {
                    String errorResponse = hasError ? "error response" : "response";
                    sendNextPendingRequest(rpcId, requestId, String.format("Received %s for undelivered RPC!", errorResponse));
                }
            }
        } else {
            log.debug("[{}][{}][{}] RPC command response is stale!", deviceId, sessionId, requestId);
        }
    }

    private void processRpcResponseStatus(SessionInfoProto sessionInfo, ToDeviceRpcResponseStatusMsg responseMsg) {
        UUID rpcId = new UUID(responseMsg.getRequestIdMSB(), responseMsg.getRequestIdLSB());
        RpcStatus status = RpcStatus.valueOf(responseMsg.getStatus());
        UUID sessionId = getSessionId(sessionInfo);
        int requestId = responseMsg.getRequestId();
        log.debug("[{}][{}][{}][{}] Processing RPC command response status: [{}]", deviceId, sessionId, rpcId, requestId, status);
        ToDeviceRpcRequestMetadata md = toDeviceRpcPendingMap.get(requestId);
        if (md != null) {
            var toDeviceRpcRequest = md.getMsg().getMsg();
            boolean persisted = toDeviceRpcRequest.isPersisted();
            boolean oneWayRpc = toDeviceRpcRequest.isOneway();
            JsonNode response = null;
            if (status.equals(RpcStatus.DELIVERED)) {
                if (oneWayRpc) {
                    toDeviceRpcPendingMap.remove(requestId);
                    if (rpcSequential) {
                        var fromDeviceRpcResponse = new FromDeviceRpcResponse(rpcId, null, null);
                        systemContext.getTbCoreDeviceRpcService().processRpcResponseFromDeviceActor(fromDeviceRpcResponse);
                    }
                } else {
                    md.setDelivered(true);
                    if (rpcSubmitStrategy.equals(RpcSubmitStrategy.SEQUENTIAL_ON_RESPONSE_FROM_DEVICE)) {
                        awaitRpcResponseFuture = scheduleAwaitRpcResponseFuture(rpcId, requestId);
                    }
                }
            } else if (status.equals(RpcStatus.TIMEOUT)) {
                Integer maxRpcRetries = toDeviceRpcRequest.getRetries();
                maxRpcRetries = maxRpcRetries == null ?
                        systemContext.getMaxRpcRetries() : Math.min(maxRpcRetries, systemContext.getMaxRpcRetries());
                if (maxRpcRetries <= md.getRetries()) {
                    if (closeTransportSessionOnRpcDeliveryTimeout) {
                        md.setRetries(0);
                        status = RpcStatus.QUEUED;
                        notifyTransportAboutSessionsCloseAndDumpSessions(TransportSessionCloseReason.RPC_DELIVERY_TIMEOUT);
                    } else {
                        toDeviceRpcPendingMap.remove(requestId);
                        status = RpcStatus.FAILED;
                        response = JacksonUtil.newObjectNode().put("error", "There was a Timeout and all retry " +
                                "attempts have been exhausted. Retry attempts set: " + maxRpcRetries);
                    }
                } else {
                    md.setRetries(md.getRetries() + 1);
                }
            }

            if (persisted) {
                systemContext.getTbRpcService().update(tenantId, buildRpc(toDeviceRpcRequest, status, response, md.getCreatedTime(), requestId));
            }
            if (rpcSubmitStrategy.equals(RpcSubmitStrategy.SEQUENTIAL_ON_RESPONSE_FROM_DEVICE)
                    && status.equals(RpcStatus.DELIVERED) && !oneWayRpc) {
                return;
            }
            if (!status.equals(RpcStatus.SENT)) {
                sendNextPendingRequest(rpcId, requestId, String.format("RPC was %s!", status.name().toLowerCase()));
            }
        } else {
            log.warn("[{}][{}][{}][{}] RPC has already been removed from pending map.", deviceId, sessionId, rpcId, requestId);
        }
    }

    private void processSubscriptionCommands(SessionInfoProto sessionInfo, SubscribeToAttributeUpdatesMsg subscribeCmd) {
        UUID sessionId = getSessionId(sessionInfo);
        if (subscribeCmd.getUnsubscribe()) {
            log.debug("[{}] Canceling attributes subscription for session: [{}]", deviceId, sessionId);
            attributeSubscriptions.remove(sessionId);
        } else {
            SessionInfoMetaData sessionMD = sessions.get(sessionId);
            if (sessionMD == null) {
                sessionMD = new SessionInfoMetaData(new SessionInfo(subscribeCmd.getSessionType(), sessionInfo.getNodeId()));
            }
            sessionMD.setSubscribedToAttributes(true);
            log.debug("[{}] Registering attributes subscription for session: [{}]", deviceId, sessionId);
            attributeSubscriptions.put(sessionId, sessionMD.getSessionInfo());
            dumpSessions();
        }
    }

    private UUID getSessionId(SessionInfoProto sessionInfo) {
        return new UUID(sessionInfo.getSessionIdMSB(), sessionInfo.getSessionIdLSB());
    }

    private void processSubscriptionCommands(SessionInfoProto sessionInfo, SubscribeToRPCMsg subscribeCmd) {
        UUID sessionId = getSessionId(sessionInfo);
        if (subscribeCmd.getUnsubscribe()) {
            log.debug("[{}] Canceling RPC subscription for session: [{}]", deviceId, sessionId);
            rpcSubscriptions.remove(sessionId);
            clearAwaitRpcResponseScheduler();
        } else {
            SessionInfoMetaData sessionMD = sessions.get(sessionId);
            if (sessionMD == null) {
                sessionMD = new SessionInfoMetaData(new SessionInfo(subscribeCmd.getSessionType(), sessionInfo.getNodeId()));
            }
            sessionMD.setSubscribedToRPC(true);
            rpcSubscriptions.put(sessionId, sessionMD.getSessionInfo());
            log.debug("[{}] Registered RPC subscription for session: [{}] Going to check for pending requests ...", deviceId, sessionId);
            sendPendingRequests(sessionId, sessionInfo.getNodeId());
            dumpSessions();
        }
    }

    private void processSessionStateMsgs(SessionInfoProto sessionInfo, SessionEventMsg msg) {
        UUID sessionId = getSessionId(sessionInfo);
        Objects.requireNonNull(sessionId);
        if (msg.getEvent() == SessionEvent.OPEN) {
            if (sessions.containsKey(sessionId)) {
                log.debug("[{}][{}] Received duplicate session open event.", deviceId, sessionId);
                return;
            }
            log.debug("[{}] Processing new session: [{}] Current sessions size: {}", deviceId, sessionId, sessions.size());

            sessions.put(sessionId, new SessionInfoMetaData(new SessionInfo(SessionType.ASYNC, sessionInfo.getNodeId())));
            if (sessions.size() == 1) {
                reportSessionOpen();
            }
            systemContext.getDeviceStateService().onDeviceActivity(tenantId, deviceId, System.currentTimeMillis());
            dumpSessions();
        } else if (msg.getEvent() == SessionEvent.CLOSED) {
            log.debug("[{}][{}] Canceling subscriptions for closed session.", deviceId, sessionId);
            sessions.remove(sessionId);
            attributeSubscriptions.remove(sessionId);
            rpcSubscriptions.remove(sessionId);
            clearAwaitRpcResponseScheduler();
            if (sessions.isEmpty()) {
                reportSessionClose();
            }
            dumpSessions();
        }
    }

    private ScheduledFuture<?> scheduleAwaitRpcResponseFuture(UUID rpcId, int requestId) {
        return scheduler.schedule(() -> {
            var md = toDeviceRpcPendingMap.remove(requestId);
            if (md == null) {
                return;
            }
            sendNextPendingRequest(rpcId, requestId, "RPC was removed from pending map due to await timeout on response from device!");
            var toDeviceRpcRequest = md.getMsg().getMsg();
            if (toDeviceRpcRequest.isPersisted()) {
                var responseAwaitTimeout = JacksonUtil.newObjectNode().put("error", "There was a timeout awaiting for RPC response from device.");
                systemContext.getTbRpcService().update(tenantId, buildRpc(toDeviceRpcRequest, RpcStatus.FAILED, responseAwaitTimeout, md.getCreatedTime(), requestId));
            }
        }, systemContext.getRpcResponseTimeout(), TimeUnit.MILLISECONDS);
    }

    private void clearAwaitRpcResponseScheduler() {
        if (rpcSubmitStrategy.equals(RpcSubmitStrategy.SEQUENTIAL_ON_RESPONSE_FROM_DEVICE) && awaitRpcResponseFuture != null) {
            awaitRpcResponseFuture.cancel(true);
        }
    }

    private void handleSessionActivity(SessionInfoProto sessionInfoProto, SubscriptionInfoProto subscriptionInfo) {
        UUID sessionId = getSessionId(sessionInfoProto);
        Objects.requireNonNull(sessionId);

        SessionInfoMetaData sessionMD = sessions.get(sessionId);
        if (sessionMD != null) {
            sessionMD.setLastActivityTime(subscriptionInfo.getLastActivityTime());
            sessionMD.setSubscribedToAttributes(subscriptionInfo.getAttributeSubscription());
            sessionMD.setSubscribedToRPC(subscriptionInfo.getRpcSubscription());
            if (subscriptionInfo.getAttributeSubscription()) {
                attributeSubscriptions.putIfAbsent(sessionId, sessionMD.getSessionInfo());
            }
            if (subscriptionInfo.getRpcSubscription()) {
                rpcSubscriptions.putIfAbsent(sessionId, sessionMD.getSessionInfo());
            }
        }
        systemContext.getDeviceStateService().onDeviceActivity(tenantId, deviceId, subscriptionInfo.getLastActivityTime());
        if (sessionMD != null) {
            dumpSessions();
        }
    }

    void processCredentialsUpdate(TbActorMsg msg) {
        if (((DeviceCredentialsUpdateNotificationMsg) msg).getDeviceCredentials().getCredentialsType() == DeviceCredentialsType.LWM2M_CREDENTIALS) {
            sessions.forEach((k, v) ->
                    notifyTransportAboutDeviceCredentialsUpdate(k, v, ((DeviceCredentialsUpdateNotificationMsg) msg).getDeviceCredentials()));
        } else {
            notifyTransportAboutSessionsCloseAndDumpSessions(TransportSessionCloseReason.CREDENTIALS_UPDATED);
        }
    }

    private void notifyTransportAboutSessionsCloseAndDumpSessions(TransportSessionCloseReason transportSessionCloseReason) {
        sessions.forEach((sessionId, sessionMd) -> notifyTransportAboutClosedSession(sessionId, sessionMd, transportSessionCloseReason));
        attributeSubscriptions.clear();
        rpcSubscriptions.clear();
        dumpSessions();
    }

    private void notifyTransportAboutClosedSessionMaxSessionsLimit(UUID sessionId, SessionInfoMetaData sessionMd) {
        attributeSubscriptions.remove(sessionId);
        rpcSubscriptions.remove(sessionId);
        notifyTransportAboutClosedSession(sessionId, sessionMd, TransportSessionCloseReason.MAX_CONCURRENT_SESSIONS_LIMIT_REACHED);
    }

    private void notifyTransportAboutClosedSession(UUID sessionId, SessionInfoMetaData sessionMd, TransportSessionCloseReason transportSessionCloseReason) {
        log.debug("{} sessionId: [{}] sessionMd: [{}]", transportSessionCloseReason.getLogMessage(), sessionId, sessionMd);
        SessionCloseNotificationProto sessionCloseNotificationProto = SessionCloseNotificationProto
                .newBuilder()
                .setMessage(transportSessionCloseReason.getNotificationMessage())
                .setReason(SessionCloseReason.forNumber(transportSessionCloseReason.getProtoNumber()))
                .build();
        ToTransportMsg msg = ToTransportMsg.newBuilder()
                .setSessionIdMSB(sessionId.getMostSignificantBits())
                .setSessionIdLSB(sessionId.getLeastSignificantBits())
                .setSessionCloseNotification(sessionCloseNotificationProto)
                .build();
        systemContext.getTbCoreToTransportService().process(sessionMd.getSessionInfo().getNodeId(), msg);
    }

    void notifyTransportAboutDeviceCredentialsUpdate(UUID sessionId, SessionInfoMetaData sessionMd, DeviceCredentials deviceCredentials) {
        ToTransportUpdateCredentialsProto.Builder notification = ToTransportUpdateCredentialsProto.newBuilder();
        notification.addCredentialsId(deviceCredentials.getCredentialsId());
        notification.addCredentialsValue(deviceCredentials.getCredentialsValue());
        ToTransportMsg msg = ToTransportMsg.newBuilder()
                .setSessionIdMSB(sessionId.getMostSignificantBits())
                .setSessionIdLSB(sessionId.getLeastSignificantBits())
                .setToTransportUpdateCredentialsNotification(notification).build();
        systemContext.getTbCoreToTransportService().process(sessionMd.getSessionInfo().getNodeId(), msg);
    }

    void processNameOrTypeUpdate(DeviceNameOrTypeUpdateMsg msg) {
        this.deviceName = msg.getDeviceName();
        this.deviceType = msg.getDeviceType();
        this.defaultMetaData = new TbMsgMetaData();
        this.defaultMetaData.putValue("deviceName", deviceName);
        this.defaultMetaData.putValue("deviceType", deviceType);
    }

    void processEdgeUpdate(DeviceEdgeUpdateMsg msg) {
        log.trace("[{}] Processing edge update {}", deviceId, msg);
        this.edgeId = msg.getEdgeId();
    }

    private void sendToTransport(GetAttributeResponseMsg responseMsg, SessionInfoProto sessionInfo) {
        ToTransportMsg msg = ToTransportMsg.newBuilder()
                .setSessionIdMSB(sessionInfo.getSessionIdMSB())
                .setSessionIdLSB(sessionInfo.getSessionIdLSB())
                .setGetAttributesResponse(responseMsg).build();
        systemContext.getTbCoreToTransportService().process(sessionInfo.getNodeId(), msg);
    }

    private void sendToTransport(AttributeUpdateNotificationMsg notificationMsg, UUID sessionId, String nodeId) {
        ToTransportMsg msg = ToTransportMsg.newBuilder()
                .setSessionIdMSB(sessionId.getMostSignificantBits())
                .setSessionIdLSB(sessionId.getLeastSignificantBits())
                .setAttributeUpdateNotification(notificationMsg).build();
        systemContext.getTbCoreToTransportService().process(nodeId, msg);
    }

    private void sendToTransport(ToDeviceRpcRequestMsg rpcMsg, UUID sessionId, String nodeId) {
        ToTransportMsg msg = ToTransportMsg.newBuilder()
                .setSessionIdMSB(sessionId.getMostSignificantBits())
                .setSessionIdLSB(sessionId.getLeastSignificantBits())
                .setToDeviceRequest(rpcMsg).build();
        systemContext.getTbCoreToTransportService().process(nodeId, msg);
    }

    private void saveRpcRequestToEdgeQueue(ToDeviceRpcRequest msg, Integer requestId) {
        ObjectNode body = JacksonUtil.newObjectNode();
        body.put("requestId", requestId);
        body.put("requestUUID", msg.getId().toString());
        body.put("oneway", msg.isOneway());
        body.put("expirationTime", msg.getExpirationTime());
        body.put("method", msg.getBody().getMethod());
        body.put("params", msg.getBody().getParams());
        body.put("persisted", msg.isPersisted());
        body.put("retries", msg.getRetries());
        body.put("additionalInfo", msg.getAdditionalInfo());

        EdgeEvent edgeEvent = EdgeUtils.constructEdgeEvent(tenantId, edgeId, EdgeEventType.DEVICE, EdgeEventActionType.RPC_CALL, deviceId, body);

        systemContext.getClusterService().onEdgeHighPriorityMsg(new EdgeHighPriorityMsg(tenantId, edgeEvent));
    }

    void restoreSessions() {
        if (systemContext.isLocalCacheType()) {
            return;
        }
        log.debug("[{}] Restoring sessions from cache", deviceId);
        DeviceSessionsCacheEntry sessionsDump;
        try {
            sessionsDump = systemContext.getDeviceSessionCacheService().get(deviceId);
        } catch (Exception e) {
            log.warn("[{}] Failed to decode device sessions from cache", deviceId);
            return;
        }
        if (sessionsDump.getSessionsCount() == 0) {
            log.debug("[{}] No session information found", deviceId);
            return;
        }
        // TODO: Take latest max allowed sessions size from cache
        for (SessionSubscriptionInfoProto sessionSubscriptionInfoProto : sessionsDump.getSessionsList()) {
            SessionInfoProto sessionInfoProto = sessionSubscriptionInfoProto.getSessionInfo();
            UUID sessionId = getSessionId(sessionInfoProto);
            SessionInfo sessionInfo = new SessionInfo(SessionType.ASYNC, sessionInfoProto.getNodeId());
            SubscriptionInfoProto subInfo = sessionSubscriptionInfoProto.getSubscriptionInfo();
            SessionInfoMetaData sessionMD = new SessionInfoMetaData(sessionInfo, subInfo.getLastActivityTime());
            sessions.put(sessionId, sessionMD);
            if (subInfo.getAttributeSubscription()) {
                attributeSubscriptions.put(sessionId, sessionInfo);
                sessionMD.setSubscribedToAttributes(true);
            }
            if (subInfo.getRpcSubscription()) {
                rpcSubscriptions.put(sessionId, sessionInfo);
                sessionMD.setSubscribedToRPC(true);
            }
            log.debug("[{}] Restored session: {}", deviceId, sessionMD);
        }
        log.debug("[{}] Restored sessions: {}, RPC subscriptions: {}, attribute subscriptions: {}", deviceId, sessions.size(), rpcSubscriptions.size(), attributeSubscriptions.size());
    }

    private void dumpSessions() {
        if (systemContext.isLocalCacheType()) {
            return;
        }
        log.debug("[{}] Dumping sessions: {}, RPC subscriptions: {}, attribute subscriptions: {} to cache", deviceId, sessions.size(), rpcSubscriptions.size(), attributeSubscriptions.size());
        List<SessionSubscriptionInfoProto> sessionsList = new ArrayList<>(sessions.size());
        sessions.forEach((uuid, sessionMD) -> {
            if (sessionMD.getSessionInfo().getType() == SessionType.SYNC) {
                return;
            }
            SessionInfo sessionInfo = sessionMD.getSessionInfo();
            SubscriptionInfoProto subscriptionInfoProto = SubscriptionInfoProto.newBuilder()
                    .setLastActivityTime(sessionMD.getLastActivityTime())
                    .setAttributeSubscription(sessionMD.isSubscribedToAttributes())
                    .setRpcSubscription(sessionMD.isSubscribedToRPC()).build();
            SessionInfoProto sessionInfoProto = SessionInfoProto.newBuilder()
                    .setSessionIdMSB(uuid.getMostSignificantBits())
                    .setSessionIdLSB(uuid.getLeastSignificantBits())
                    .setNodeId(sessionInfo.getNodeId()).build();
            sessionsList.add(SessionSubscriptionInfoProto.newBuilder()
                    .setSessionInfo(sessionInfoProto)
                    .setSubscriptionInfo(subscriptionInfoProto).build());
            log.debug("[{}] Dumping session: {}", deviceId, sessionMD);
        });
        systemContext.getDeviceSessionCacheService()
                .put(deviceId, DeviceSessionsCacheEntry.newBuilder()
                        .addAllSessions(sessionsList).build());
    }

    void init(TbActorCtx ctx) {
        List<Rpc> inFlight = loadInFlightRpcs();
        int maxPersistedId = inFlight.stream().map(Rpc::getRequestId).filter(Objects::nonNull)
                .mapToInt(Integer::intValue).max().orElse(-1);
        rpcSeq = Math.max(rpcSeq, maxPersistedId + 1);
        for (Rpc rpc : inFlight) {
            restorePendingRpc(ctx, rpc);
        }
    }

    void checkSessionsTimeout() {
        final long expTime = System.currentTimeMillis() - systemContext.getSessionInactivityTimeout();
        List<UUID> expiredIds = null;

        for (Map.Entry<UUID, SessionInfoMetaData> kv : sessions.entrySet()) { //entry set are cached for stable sessions
            if (kv.getValue().getLastActivityTime() < expTime) {
                final UUID id = kv.getKey();
                if (expiredIds == null) {
                    expiredIds = new ArrayList<>(1); //most of the expired sessions is a single event
                }
                expiredIds.add(id);
            }
        }

        if (expiredIds != null) {
            int removed = 0;
            for (UUID id : expiredIds) {
                final SessionInfoMetaData session = sessions.remove(id);
                rpcSubscriptions.remove(id);
                attributeSubscriptions.remove(id);
                if (session != null) {
                    removed++;
                    notifyTransportAboutClosedSession(id, session, TransportSessionCloseReason.SESSION_TIMEOUT);
                }
            }
            if (removed != 0) {
                dumpSessions();
            }
        }

    }

}
