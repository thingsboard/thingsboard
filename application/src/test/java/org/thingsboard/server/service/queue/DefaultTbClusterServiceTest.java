// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.service.queue;

import com.fasterxml.jackson.core.type.TypeReference;
import com.google.common.collect.Sets;
import lombok.extern.slf4j.Slf4j;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit4.SpringRunner;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.cache.TbTransactionalCache;
import org.thingsboard.server.cluster.TbClusterService;
import org.thingsboard.server.common.data.DataConstants;
import org.thingsboard.server.common.data.Device;
import org.thingsboard.server.common.data.DeviceProfile;
import org.thingsboard.server.common.data.agent.AgentAppEvent;
import org.thingsboard.server.common.data.agent.AgentAppEventActionType;
import org.thingsboard.server.common.data.agent.AgentBulkAction;
import org.thingsboard.server.common.data.agent.BulkOperationRequest;
import org.thingsboard.server.common.data.agent.ProcessingStartStatus;
import org.thingsboard.server.common.data.agent.step.state.AgentAppStepState;
import org.thingsboard.server.common.data.agent.step.state.ComposeDownStepState;
import org.thingsboard.server.common.data.agent.step.state.StepField;
import org.thingsboard.server.common.data.asset.Asset;
import org.thingsboard.server.common.data.id.AgentAppEventId;
import org.thingsboard.server.common.data.id.AgentApplicationId;
import org.thingsboard.server.common.data.id.AgentBulkActionId;
import org.thingsboard.server.common.data.id.AssetId;
import org.thingsboard.server.common.data.id.AssetProfileId;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.DeviceProfileId;
import org.thingsboard.server.common.data.id.AgentId;
import org.thingsboard.server.common.data.id.EdgeId;
import org.thingsboard.server.common.data.id.QueueId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.data.msg.TbMsgType;
import org.thingsboard.server.common.data.queue.Queue;
import org.thingsboard.server.common.msg.TbMsg;
import org.thingsboard.server.common.msg.TbMsgMetaData;
import org.thingsboard.server.common.msg.queue.ServiceType;
import org.thingsboard.server.common.msg.queue.TopicPartitionInfo;
import org.thingsboard.server.common.msg.rpc.FromDeviceRpcResponse;
import org.thingsboard.server.dao.cf.CalculatedFieldService;
import org.thingsboard.server.dao.edge.EdgeService;
import org.thingsboard.server.dao.group.EntityGroupService;
import org.thingsboard.server.dao.ota.OtaPackageStateService;
import org.thingsboard.server.gen.integration.ToIntegrationExecutorNotificationMsg;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.queue.TbQueueCallback;
import org.thingsboard.server.queue.TbQueueProducer;
import org.thingsboard.server.queue.common.DefaultTbQueueMsgHeaders;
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
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

@Slf4j
@RunWith(SpringRunner.class)
@ContextConfiguration(classes = DefaultTbClusterService.class)
public class DefaultTbClusterServiceTest {

    public static final String MONOLITH = "monolith";

    public static final String CORE = "core";

    public static final String RULE_ENGINE = "rule_engine";

    public static final String TRANSPORT = "transport";

    public static final String UNKNOWN_SERVICE_ID = "not-a-cluster-member";

    @MockitoBean
    protected TbDeviceProfileCache deviceProfileCache;
    @MockitoBean
    protected TbAssetProfileCache assetProfileCache;
    @MockitoBean
    protected GatewayNotificationsService gatewayNotificationsService;
    @MockitoBean
    protected EntityGroupService entityGroupService;
    @MockitoBean
    protected EdgeService edgeService;
    @MockitoBean
    protected DbCallbackExecutorService dbCallbackExecutor;
    @MockitoBean
    protected PartitionService partitionService;
    @MockitoBean
    protected TbQueueProducerProvider producerProvider;
    @MockitoBean
    protected TbRuleEngineProducerService ruleEngineProducerService;
    @MockitoBean
    protected TbTransactionalCache<EdgeId, String> edgeCache;
    @MockitoBean
    protected TbTransactionalCache<AgentId, String> agentIdServiceIdCache;
    @MockitoBean
    protected CalculatedFieldService calculatedFieldService;

    @MockitoBean
    protected TopicService topicService;
    @MockitoBean
    protected OtaPackageStateService otaPackageStateService;
    @MockitoSpyBean
    protected TbClusterService clusterService;

    @Before
    public void setUp() {
        lenient().when(topicService.getNotificationsTopic(any(), any())).thenAnswer(invocation -> {
            ServiceType serviceType = invocation.getArgument(0);
            String serviceId = invocation.getArgument(1);
            return new TopicPartitionInfo(serviceType.name().toLowerCase() + ".notifications." + serviceId, null, null, false);
        });
        lenient().when(topicService.getCalculatedFieldNotificationsTopic(any())).thenAnswer(invocation -> {
            String serviceId = invocation.getArgument(0);
            return new TopicPartitionInfo("calculated_field.notifications." + serviceId, null, null, false);
        });
    }

    @Test
    public void testOnQueueChangeSingleMonolith() {
        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet(MONOLITH));
        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(MONOLITH));
        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(MONOLITH));

        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineNotificationMsg>> tbQueueProducer = mock(TbQueueProducer.class);

        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(tbQueueProducer);

        clusterService.onQueuesUpdate(List.of(createTestQueue()));

        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, MONOLITH);
        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_CORE), any());
        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_TRANSPORT), any());

        verify(tbQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, MONOLITH)), any(TbProtoQueueMsg.class), isNull());

        verify(producerProvider, never()).getTbCoreNotificationsMsgProducer();
        verify(producerProvider, never()).getTransportNotificationsMsgProducer();
    }

    @Test
    public void testOnQueueChangeMultipleMonoliths() {
        String monolith1 = MONOLITH + 1;
        String monolith2 = MONOLITH + 2;
        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet(monolith1, monolith2));
        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(monolith1, monolith2));
        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(monolith1, monolith2));

        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineNotificationMsg>> tbQueueProducer = mock(TbQueueProducer.class);

        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(tbQueueProducer);

        clusterService.onQueuesUpdate(List.of(createTestQueue()));

        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith1);
        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith2);
        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_CORE), any());
        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_TRANSPORT), any());

        verify(tbQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith1)), any(TbProtoQueueMsg.class), isNull());
        verify(tbQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith2)), any(TbProtoQueueMsg.class), isNull());

        verify(producerProvider, never()).getTbCoreNotificationsMsgProducer();
        verify(producerProvider, never()).getTransportNotificationsMsgProducer();
    }

    @Test
    public void testOnQueueChangeSingleMonolithAndSingleRemoteTransport() {
        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet(MONOLITH));
        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(MONOLITH));
        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(MONOLITH, TRANSPORT));

        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineNotificationMsg>> tbREQueueProducer = mock(TbQueueProducer.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToTransportMsg>> tbTransportQueueProducer = mock(TbQueueProducer.class);

        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(tbREQueueProducer);
        when(producerProvider.getTransportNotificationsMsgProducer()).thenReturn(tbTransportQueueProducer);

        clusterService.onQueuesUpdate(List.of(createTestQueue()));

        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, MONOLITH);
        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_TRANSPORT, TRANSPORT);
        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_CORE), any());

        verify(tbREQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, MONOLITH)), any(TbProtoQueueMsg.class), isNull());

        verify(tbTransportQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, TRANSPORT)), any(TbProtoQueueMsg.class), isNull());
        verify(tbTransportQueueProducer, never())
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, MONOLITH)), any(TbProtoQueueMsg.class), isNull());

        verify(tbTransportQueueProducer, never())
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_CORE, MONOLITH)), any(TbProtoQueueMsg.class), isNull());

        verify(producerProvider, never()).getTbCoreNotificationsMsgProducer();
    }

    @Test
    public void testOnDeviceCertificateRevokedNotifiesEveryTransportService() {
        // Service info regenerated with fresh system info lists no transports
        when(partitionService.getAllServices(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(
                TransportProtos.ServiceInfo.newBuilder().setServiceId(MONOLITH).build(),
                TransportProtos.ServiceInfo.newBuilder().setServiceId(TRANSPORT).build()));
        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(MONOLITH, TRANSPORT));
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToTransportMsg>> tbTransportQueueProducer = mock(TbQueueProducer.class);
        when(producerProvider.getTransportNotificationsMsgProducer()).thenReturn(tbTransportQueueProducer);

        clusterService.onDeviceCertificateRevoked(TenantId.fromUUID(UUID.randomUUID()), "hash", null);

        verify(tbTransportQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, MONOLITH)), any(TbProtoQueueMsg.class), isNull());
        verify(tbTransportQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, TRANSPORT)), any(TbProtoQueueMsg.class), isNull());
    }

    @Test
    public void testOnQueueChangeMultipleMicroservices() {
        String monolith1 = MONOLITH + 1;
        String monolith2 = MONOLITH + 2;

        String core1 = CORE + 1;
        String core2 = CORE + 2;

        String ruleEngine1 = RULE_ENGINE + 1;
        String ruleEngine2 = RULE_ENGINE + 2;

        String transport1 = TRANSPORT + 1;
        String transport2 = TRANSPORT + 2;

        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet(monolith1, monolith2, ruleEngine1, ruleEngine2));
        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(monolith1, monolith2, core1, core2));
        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(monolith1, monolith2, transport1, transport2));

        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineNotificationMsg>> tbREQueueProducer = mock(TbQueueProducer.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToCoreNotificationMsg>> tbCoreQueueProducer = mock(TbQueueProducer.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToTransportMsg>> tbTransportQueueProducer = mock(TbQueueProducer.class);

        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(tbREQueueProducer);
        when(producerProvider.getTbCoreNotificationsMsgProducer()).thenReturn(tbCoreQueueProducer);
        when(producerProvider.getTransportNotificationsMsgProducer()).thenReturn(tbTransportQueueProducer);

        clusterService.onQueuesUpdate(List.of(createTestQueue()));

        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith1);
        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith2);
        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, ruleEngine1);
        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, ruleEngine2);

        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_CORE, core1);
        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_CORE, core2);
        verify(topicService, never()).getNotificationsTopic(ServiceType.TB_CORE, monolith1);
        verify(topicService, never()).getNotificationsTopic(ServiceType.TB_CORE, monolith2);

        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_TRANSPORT, transport1);
        verify(topicService, times(1)).getNotificationsTopic(ServiceType.TB_TRANSPORT, transport2);
        verify(topicService, never()).getNotificationsTopic(ServiceType.TB_TRANSPORT, monolith1);
        verify(topicService, never()).getNotificationsTopic(ServiceType.TB_TRANSPORT, monolith2);

        verify(tbREQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith1)), any(TbProtoQueueMsg.class), isNull());
        verify(tbREQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, monolith2)), any(TbProtoQueueMsg.class), isNull());
        verify(tbREQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, ruleEngine1)), any(TbProtoQueueMsg.class), isNull());
        verify(tbREQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_RULE_ENGINE, ruleEngine2)), any(TbProtoQueueMsg.class), isNull());

        verify(tbCoreQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_CORE, core1)), any(TbProtoQueueMsg.class), isNull());
        verify(tbCoreQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_CORE, core2)), any(TbProtoQueueMsg.class), isNull());
        verify(tbCoreQueueProducer, never())
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_CORE, monolith1)), any(TbProtoQueueMsg.class), isNull());
        verify(tbCoreQueueProducer, never())
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_CORE, monolith2)), any(TbProtoQueueMsg.class), isNull());

        verify(tbTransportQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, transport1)), any(TbProtoQueueMsg.class), isNull());
        verify(tbTransportQueueProducer, times(1))
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, transport2)), any(TbProtoQueueMsg.class), isNull());
        verify(tbTransportQueueProducer, never())
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, monolith1)), any(TbProtoQueueMsg.class), isNull());
        verify(tbTransportQueueProducer, never())
                .send(eq(topicService.getNotificationsTopic(ServiceType.TB_TRANSPORT, monolith2)), any(TbProtoQueueMsg.class), isNull());
    }

    @Test
    public void testOnQueuesUpdateIsSentToIntegrationExecutors() {
        TbQueueProducer<TbProtoQueueMsg<ToIntegrationExecutorNotificationMsg>> tbIeQueueProducer = mockQueueNotificationTargetsWithIntegrationExecutors();

        clusterService.onQueuesUpdate(List.of(createTestQueue()));

        ArgumentCaptor<TbProtoQueueMsg<ToIntegrationExecutorNotificationMsg>> msgCaptor = ArgumentCaptor.forClass(TbProtoQueueMsg.class);
        verify(tbIeQueueProducer).send(eq(topicService.getNotificationsTopic(ServiceType.TB_INTEGRATION_EXECUTOR, "ie1")), msgCaptor.capture(), isNull());
        verifyNoMoreInteractions(tbIeQueueProducer);
        ToIntegrationExecutorNotificationMsg ieMsg = msgCaptor.getValue().getValue();
        assertThat(ieMsg.getQueueUpdateMsgsCount()).isEqualTo(1);
        assertThat(ieMsg.getQueueUpdateMsgs(0).getQueueName()).isEqualTo(DataConstants.MAIN_QUEUE_NAME);
        assertThat(ieMsg.hasComponentLifecycle()).isFalse();
    }

    @Test
    public void testOnQueuesDeleteIsSentToIntegrationExecutors() {
        TbQueueProducer<TbProtoQueueMsg<ToIntegrationExecutorNotificationMsg>> tbIeQueueProducer = mockQueueNotificationTargetsWithIntegrationExecutors();

        clusterService.onQueuesDelete(List.of(createTestQueue()));

        ArgumentCaptor<TbProtoQueueMsg<ToIntegrationExecutorNotificationMsg>> msgCaptor = ArgumentCaptor.forClass(TbProtoQueueMsg.class);
        verify(tbIeQueueProducer).send(eq(topicService.getNotificationsTopic(ServiceType.TB_INTEGRATION_EXECUTOR, "ie1")), msgCaptor.capture(), isNull());
        verifyNoMoreInteractions(tbIeQueueProducer);
        ToIntegrationExecutorNotificationMsg ieMsg = msgCaptor.getValue().getValue();
        assertThat(ieMsg.getQueueDeleteMsgsCount()).isEqualTo(1);
        assertThat(ieMsg.getQueueDeleteMsgs(0).getQueueName()).isEqualTo(DataConstants.MAIN_QUEUE_NAME);
        assertThat(ieMsg.hasComponentLifecycle()).isFalse();
    }

    // The monolith and the core run an integration executor too, but already apply queue updates from their own notifications
    private TbQueueProducer<TbProtoQueueMsg<ToIntegrationExecutorNotificationMsg>> mockQueueNotificationTargetsWithIntegrationExecutors() {
        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet(MONOLITH, RULE_ENGINE));
        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(MONOLITH, CORE));
        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(MONOLITH));
        when(partitionService.getAllServiceIds(ServiceType.TB_INTEGRATION_EXECUTOR)).thenReturn(Sets.newHashSet(MONOLITH, CORE, "ie1"));

        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(mock(TbQueueProducer.class));
        when(producerProvider.getTbCoreNotificationsMsgProducer()).thenReturn(mock(TbQueueProducer.class));
        TbQueueProducer<TbProtoQueueMsg<ToIntegrationExecutorNotificationMsg>> tbIeQueueProducer = mock(TbQueueProducer.class);
        when(producerProvider.getTbIntegrationExecutorNotificationsMsgProducer()).thenReturn(tbIeQueueProducer);
        return tbIeQueueProducer;
    }

    @Test
    public void testPushNotificationToCoreWithRestApiCallResponseMsgProto() {
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callbackMock = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToCoreNotificationMsg>> tbCoreQueueProducer = mock(TbQueueProducer.class);

        doReturn(tpi).when(topicService).getNotificationsTopic(any(ServiceType.class), any(String.class));
        when(partitionService.isKnownServiceId(ServiceType.TB_CORE, CORE)).thenReturn(true);
        when(producerProvider.getTbCoreNotificationsMsgProducer()).thenReturn(tbCoreQueueProducer);
        TransportProtos.RestApiCallResponseMsgProto responseMsgProto = TransportProtos.RestApiCallResponseMsgProto.getDefaultInstance();
        TransportProtos.ToCoreNotificationMsg toCoreNotificationMsg = TransportProtos.ToCoreNotificationMsg.newBuilder().setRestApiCallResponseMsg(responseMsgProto).build();

        clusterService.pushNotificationToCore(CORE, responseMsgProto, callbackMock);

        verify(topicService).getNotificationsTopic(ServiceType.TB_CORE, CORE);
        verify(producerProvider).getTbCoreNotificationsMsgProducer();
        ArgumentCaptor<TbProtoQueueMsg<TransportProtos.ToCoreNotificationMsg>> protoQueueMsgArgumentCaptor = ArgumentCaptor.forClass(TbProtoQueueMsg.class);
        verify(tbCoreQueueProducer).send(eq(tpi), protoQueueMsgArgumentCaptor.capture(), eq(callbackMock));
        TbProtoQueueMsg<TransportProtos.ToCoreNotificationMsg> protoQueueMsgArgumentCaptorValue = protoQueueMsgArgumentCaptor.getValue();
        assertThat(protoQueueMsgArgumentCaptorValue.getKey()).isNotNull();
        assertThat(protoQueueMsgArgumentCaptorValue.getValue()).isEqualTo(toCoreNotificationMsg);
        assertThat(protoQueueMsgArgumentCaptorValue.getHeaders().getData()).isEqualTo(new DefaultTbQueueMsgHeaders().getData());
        // a live member is accepted without falling back to the fail-open / recently-seen checks
        verify(partitionService, never()).getAllServiceIds(ServiceType.TB_CORE);
    }

    @Test
    public void testPushNotificationToCoreToUnknownServiceIdIsSkipped() {
        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(CORE));
        TbQueueCallback callback = mock(TbQueueCallback.class);

        clusterService.pushNotificationToCore(UNKNOWN_SERVICE_ID, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_CORE), eq(UNKNOWN_SERVICE_ID));
        verify(producerProvider, never()).getTbCoreNotificationsMsgProducer();
        verify(callback, times(1)).onSuccess(isNull());
        verify(callback, never()).onFailure(any(Throwable.class));
    }

    @Test
    public void testPushNotificationToCoreToRecentlySeenButOfflineServiceIdIsSent() {
        String offlineCore = "core-offline";
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToCoreNotificationMsg>> tbCoreQueueProducer = mock(TbQueueProducer.class);

        // offlineCore was a cluster member moments ago but has dropped out of the current live snapshot
        ((DefaultTbClusterService) clusterService).onServiceListChanged(new ServiceListChangedEvent(
                List.of(TransportProtos.ServiceInfo.newBuilder().setServiceId(offlineCore).addServiceTypes(ServiceType.TB_CORE.name()).build()),
                TransportProtos.ServiceInfo.newBuilder().setServiceId(CORE).addServiceTypes(ServiceType.TB_CORE.name()).build()));

        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(CORE));
        doReturn(tpi).when(topicService).getNotificationsTopic(ServiceType.TB_CORE, offlineCore);
        when(producerProvider.getTbCoreNotificationsMsgProducer()).thenReturn(tbCoreQueueProducer);

        clusterService.pushNotificationToCore(offlineCore, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(tbCoreQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
    }

    @Test
    public void testPushNotificationToCoreToKnownServiceIdIsSent() {
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToCoreNotificationMsg>> tbCoreQueueProducer = mock(TbQueueProducer.class);

        when(partitionService.isKnownServiceId(ServiceType.TB_CORE, CORE)).thenReturn(true);
        doReturn(tpi).when(topicService).getNotificationsTopic(ServiceType.TB_CORE, CORE);
        when(producerProvider.getTbCoreNotificationsMsgProducer()).thenReturn(tbCoreQueueProducer);

        clusterService.pushNotificationToCore(CORE, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(tbCoreQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
        // a live member is accepted without falling back to the fail-open / recently-seen checks
        verify(partitionService, never()).getAllServiceIds(ServiceType.TB_CORE);
    }

    @Test
    public void testPushNotificationToCoreFailsOpenWhenClusterTopologyIsUnknown() {
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToCoreNotificationMsg>> tbCoreQueueProducer = mock(TbQueueProducer.class);

        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet());
        doReturn(tpi).when(topicService).getNotificationsTopic(any(ServiceType.class), any(String.class));
        when(producerProvider.getTbCoreNotificationsMsgProducer()).thenReturn(tbCoreQueueProducer);

        clusterService.pushNotificationToCore(UNKNOWN_SERVICE_ID, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(tbCoreQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
    }

    @Test
    public void testPushNotificationToRuleEngineToUnknownServiceIdIsSkipped() {
        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet(RULE_ENGINE));
        TbQueueCallback callback = mock(TbQueueCallback.class);

        clusterService.pushNotificationToRuleEngine(UNKNOWN_SERVICE_ID, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_RULE_ENGINE), eq(UNKNOWN_SERVICE_ID));
        verify(producerProvider, never()).getRuleEngineNotificationsMsgProducer();
        verify(callback, times(1)).onSuccess(isNull());
        verify(callback, never()).onFailure(any(Throwable.class));
    }

    @Test
    public void testPushNotificationToRuleEngineToRecentlySeenButOfflineServiceIdIsSent() {
        String offlineRuleEngine = "rule-engine-offline";
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineNotificationMsg>> tbRuleEngineQueueProducer = mock(TbQueueProducer.class);

        // offlineRuleEngine was a cluster member moments ago but has dropped out of the current live snapshot
        ((DefaultTbClusterService) clusterService).onServiceListChanged(new ServiceListChangedEvent(
                List.of(TransportProtos.ServiceInfo.newBuilder().setServiceId(offlineRuleEngine).addServiceTypes(ServiceType.TB_RULE_ENGINE.name()).build()),
                TransportProtos.ServiceInfo.newBuilder().setServiceId(RULE_ENGINE).addServiceTypes(ServiceType.TB_RULE_ENGINE.name()).build()));

        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet(RULE_ENGINE));
        doReturn(tpi).when(topicService).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, offlineRuleEngine);
        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(tbRuleEngineQueueProducer);

        clusterService.pushNotificationToRuleEngine(offlineRuleEngine, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(tbRuleEngineQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
    }

    @Test
    public void testPushNotificationToRuleEngineToKnownServiceIdIsSent() {
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineNotificationMsg>> tbRuleEngineQueueProducer = mock(TbQueueProducer.class);

        when(partitionService.isKnownServiceId(ServiceType.TB_RULE_ENGINE, RULE_ENGINE)).thenReturn(true);
        doReturn(tpi).when(topicService).getNotificationsTopic(ServiceType.TB_RULE_ENGINE, RULE_ENGINE);
        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(tbRuleEngineQueueProducer);

        clusterService.pushNotificationToRuleEngine(RULE_ENGINE, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(tbRuleEngineQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
        // a live member is accepted without falling back to the fail-open / recently-seen checks
        verify(partitionService, never()).getAllServiceIds(ServiceType.TB_RULE_ENGINE);
    }

    @Test
    public void testPushNotificationToRuleEngineFailsOpenWhenClusterTopologyIsUnknown() {
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineNotificationMsg>> tbRuleEngineQueueProducer = mock(TbQueueProducer.class);

        when(partitionService.getAllServiceIds(ServiceType.TB_RULE_ENGINE)).thenReturn(Sets.newHashSet());
        doReturn(tpi).when(topicService).getNotificationsTopic(any(ServiceType.class), any(String.class));
        when(producerProvider.getRuleEngineNotificationsMsgProducer()).thenReturn(tbRuleEngineQueueProducer);

        clusterService.pushNotificationToRuleEngine(UNKNOWN_SERVICE_ID, new FromDeviceRpcResponse(UUID.randomUUID(), null, null), callback);

        verify(tbRuleEngineQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
    }

    @Test
    public void testPushNotificationToTransportToUnknownServiceIdIsSkipped() {
        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(TRANSPORT));
        TbQueueCallback callback = mock(TbQueueCallback.class);

        clusterService.pushNotificationToTransport(UNKNOWN_SERVICE_ID, TransportProtos.ToTransportMsg.getDefaultInstance(), callback);

        verify(topicService, never()).getNotificationsTopic(eq(ServiceType.TB_TRANSPORT), eq(UNKNOWN_SERVICE_ID));
        verify(producerProvider, never()).getTransportNotificationsMsgProducer();
        verify(callback, times(1)).onSuccess(isNull());
        verify(callback, never()).onFailure(any(Throwable.class));
    }

    @Test
    public void testPushNotificationToTransportToKnownServiceIdIsSent() {
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToTransportMsg>> tbTransportQueueProducer = mock(TbQueueProducer.class);

        when(partitionService.isKnownServiceId(ServiceType.TB_TRANSPORT, TRANSPORT)).thenReturn(true);
        doReturn(tpi).when(topicService).getNotificationsTopic(ServiceType.TB_TRANSPORT, TRANSPORT);
        when(producerProvider.getTransportNotificationsMsgProducer()).thenReturn(tbTransportQueueProducer);

        clusterService.pushNotificationToTransport(TRANSPORT, TransportProtos.ToTransportMsg.getDefaultInstance(), callback);

        verify(tbTransportQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
        // a live member is accepted without falling back to the fail-open / recently-seen checks
        verify(partitionService, never()).getAllServiceIds(ServiceType.TB_TRANSPORT);
    }

    @Test
    public void testPushNotificationToTransportToRecentlySeenButOfflineServiceIdIsSent() {
        String offlineTransport = "transport-offline";
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToTransportMsg>> tbTransportQueueProducer = mock(TbQueueProducer.class);

        // offlineTransport was a cluster member moments ago but has dropped out of the current live snapshot
        ((DefaultTbClusterService) clusterService).onServiceListChanged(new ServiceListChangedEvent(
                List.of(TransportProtos.ServiceInfo.newBuilder().setServiceId(offlineTransport).addServiceTypes(ServiceType.TB_TRANSPORT.name()).build()),
                TransportProtos.ServiceInfo.newBuilder().setServiceId(TRANSPORT).addServiceTypes(ServiceType.TB_TRANSPORT.name()).build()));

        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet(TRANSPORT));
        doReturn(tpi).when(topicService).getNotificationsTopic(ServiceType.TB_TRANSPORT, offlineTransport);
        when(producerProvider.getTransportNotificationsMsgProducer()).thenReturn(tbTransportQueueProducer);

        clusterService.pushNotificationToTransport(offlineTransport, TransportProtos.ToTransportMsg.getDefaultInstance(), callback);

        verify(tbTransportQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
    }

    @Test
    public void testPushNotificationToTransportFailsOpenWhenClusterTopologyIsUnknown() {
        TopicPartitionInfo tpi = mock(TopicPartitionInfo.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToTransportMsg>> tbTransportQueueProducer = mock(TbQueueProducer.class);

        when(partitionService.getAllServiceIds(ServiceType.TB_TRANSPORT)).thenReturn(Sets.newHashSet());
        doReturn(tpi).when(topicService).getNotificationsTopic(any(ServiceType.class), any(String.class));
        when(producerProvider.getTransportNotificationsMsgProducer()).thenReturn(tbTransportQueueProducer);

        clusterService.pushNotificationToTransport(UNKNOWN_SERVICE_ID, TransportProtos.ToTransportMsg.getDefaultInstance(), callback);

        verify(tbTransportQueueProducer, times(1)).send(eq(tpi), any(TbProtoQueueMsg.class), eq(callback));
    }

    @Test
    public void testPushMsgToRuleEngineWithTenantIdIsNullUuidAndEntityIsTenantUseQueueFromMsgIsTrue() {
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineMsg>> tbREQueueProducer = mock(TbQueueProducer.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);

        TenantId tenantId = TenantId.fromUUID(UUID.fromString("3c8bd350-1239-4a3b-b9c3-4dd76f8e20f1"));
        TbMsg requestMsg = TbMsg.newMsg()
                .queueName(DataConstants.HP_QUEUE_NAME)
                .type(TbMsgType.REST_API_REQUEST)
                .originator(tenantId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(TbMsg.EMPTY_JSON_OBJECT)
                .build();

        when(producerProvider.getRuleEngineMsgProducer()).thenReturn(tbREQueueProducer);

        clusterService.pushMsgToRuleEngine(TenantId.SYS_TENANT_ID, tenantId, requestMsg, true, callback);

        verify(producerProvider).getRuleEngineMsgProducer();
        verify(ruleEngineProducerService).sendToRuleEngine(tbREQueueProducer, tenantId, requestMsg, callback);
    }

    @Test
    public void testPushMsgToRuleEngineWithTenantIdIsNullUuidAndEntityIsDevice() {
        TenantId tenantId = TenantId.SYS_TENANT_ID;
        DeviceId deviceId = new DeviceId(UUID.fromString("aa6d112d-2914-4a22-a9e3-bee33edbdb14"));
        TbMsg requestMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(TbMsg.EMPTY_JSON_OBJECT)
                .build();
        TbQueueCallback callback = mock(TbQueueCallback.class);

        clusterService.pushMsgToRuleEngine(tenantId, deviceId, requestMsg, false, callback);

        verifyNoMoreInteractions(partitionService, producerProvider);
    }

    @Test
    public void testPushMsgToRuleEngineWithTenantIdIsNotNullUuidUseQueueFromMsgIsTrue() {
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineMsg>> tbREQueueProducer = mock(TbQueueProducer.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);

        TenantId tenantId = TenantId.fromUUID(UUID.fromString("3c8bd350-1239-4a3b-b9c3-4dd76f8e20f1"));
        DeviceId deviceId = new DeviceId(UUID.fromString("adbb9d41-3367-40fd-9e74-7dd7cc5d30cf"));
        DeviceProfile deviceProfile = new DeviceProfile(new DeviceProfileId(UUID.fromString("552f5d6d-0b2b-43e1-a7d2-a51cb2a96927")));
        TbMsg requestMsg = TbMsg.newMsg()
                .queueName(DataConstants.HP_QUEUE_NAME)
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(TbMsg.EMPTY_JSON_OBJECT)
                .build();

        when(deviceProfileCache.get(any(TenantId.class), any(DeviceId.class))).thenReturn(deviceProfile);
        when(producerProvider.getRuleEngineMsgProducer()).thenReturn(tbREQueueProducer);

        clusterService.pushMsgToRuleEngine(tenantId, deviceId, requestMsg, true, callback);

        verify(producerProvider).getRuleEngineMsgProducer();
        verify(ruleEngineProducerService).sendToRuleEngine(tbREQueueProducer, tenantId, requestMsg, callback);
    }

    @Test
    public void testPushMsgToRuleEngineUseQueueFromMsgIsFalse() {
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToRuleEngineMsg>> tbREQueueProducer = mock(TbQueueProducer.class);
        TbQueueCallback callback = mock(TbQueueCallback.class);

        TenantId tenantId = TenantId.fromUUID(UUID.fromString("5377c8d0-26e5-4d81-84c6-4344043973c8"));
        DeviceId deviceId = new DeviceId(UUID.fromString("016c2abb-f46f-49f9-a83d-4d28b803cfe6"));
        DeviceProfile deviceProfile = new DeviceProfile(new DeviceProfileId(UUID.fromString("dc5766e2-1a32-4022-859b-743050097ab7")));
        deviceProfile.setDefaultQueueName(DataConstants.MAIN_QUEUE_NAME);
        TbMsg requestMsg = TbMsg.newMsg()
                .type(TbMsgType.REST_API_REQUEST)
                .originator(deviceId)
                .copyMetaData(TbMsgMetaData.EMPTY)
                .data(TbMsg.EMPTY_JSON_OBJECT)
                .build();

        when(deviceProfileCache.get(any(TenantId.class), any(DeviceId.class))).thenReturn(deviceProfile);
        when(producerProvider.getRuleEngineMsgProducer()).thenReturn(tbREQueueProducer);

        clusterService.pushMsgToRuleEngine(tenantId, deviceId, requestMsg, false, callback);

        verify(producerProvider).getRuleEngineMsgProducer();
        TbMsg expectedMsg = requestMsg.transform(DataConstants.MAIN_QUEUE_NAME);
        ArgumentCaptor<TbMsg> actualMsg = ArgumentCaptor.forClass(TbMsg.class);
        verify(ruleEngineProducerService).sendToRuleEngine(eq(tbREQueueProducer), eq(tenantId), actualMsg.capture(), eq(callback));
        assertThat(actualMsg.getValue()).usingRecursiveComparison().ignoringFields("ctx").isEqualTo(expectedMsg);
    }

    @Test
    public void testRouteToAgentOnCacheHitTargetsTheOwningServiceOnly() {
        AgentId agentId = new AgentId(UUID.randomUUID());
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToAgentNotificationMsg>> producer = mockAgentNotificationsProducer();
        when(agentIdServiceIdCache.get(agentId)).thenReturn(() -> CORE);

        clusterService.onAgentAppEvent(TenantId.SYS_TENANT_ID, agentId, agentAppEvent(ProcessingStartStatus.PENDING, null));

        verify(topicService, times(1)).getAgentNotificationsTopic(CORE);
        verify(partitionService, never()).getAllServiceIds(ServiceType.TB_CORE);
        verify(producer, times(1)).send(any(), any(), isNull());
    }

    @Test
    public void testRouteToAgentOnCacheMissBroadcastsToEveryCore() {
        AgentId agentId = new AgentId(UUID.randomUUID());
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToAgentNotificationMsg>> producer = mockAgentNotificationsProducer();
        when(agentIdServiceIdCache.get(agentId)).thenReturn(null);
        when(partitionService.getAllServiceIds(ServiceType.TB_CORE)).thenReturn(Sets.newHashSet(CORE, MONOLITH));

        clusterService.onAgentAppEvent(TenantId.SYS_TENANT_ID, agentId, agentAppEvent(ProcessingStartStatus.PENDING, null));

        verify(topicService, times(1)).getAgentNotificationsTopic(CORE);
        verify(topicService, times(1)).getAgentNotificationsTopic(MONOLITH);
        verify(producer, times(2)).send(any(), any(), isNull());
    }

    @Test
    public void testOnAgentAppEventCarriesTheDeliveredFlagAndZeroFillsAMissingApplicationId() {
        AgentId agentId = new AgentId(UUID.randomUUID());
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        mockAgentNotificationsProducer();
        when(agentIdServiceIdCache.get(agentId)).thenReturn(() -> CORE);

        AgentAppEvent event = agentAppEvent(ProcessingStartStatus.DELIVERED, null);
        clusterService.onAgentAppEvent(tenantId, agentId, event);

        TransportProtos.AgentAppEventNotificationProto proto = capturedAgentAppEventProto();
        assertThat(proto.getDelivered()).isTrue();
        assertThat(proto.getCancelled()).isFalse();
        assertThat(new UUID(proto.getTenantIdMSB(), proto.getTenantIdLSB())).isEqualTo(tenantId.getId());
        assertThat(new UUID(proto.getAgentIdMSB(), proto.getAgentIdLSB())).isEqualTo(agentId.getId());
        assertThat(new UUID(proto.getEventIdMSB(), proto.getEventIdLSB())).isEqualTo(event.getId().getId());
        assertThat(proto.getApplicationIdMSB()).isZero();
        assertThat(proto.getApplicationIdLSB()).isZero();
        assertThat(proto.getActionType()).isEqualTo(AgentAppEventActionType.AGENT_UPGRADE.name());
    }

    @Test
    public void testOnAgentAppEventOfANotYetDeliveredEventClearsTheDeliveredFlag() {
        AgentId agentId = new AgentId(UUID.randomUUID());
        AgentApplicationId applicationId = new AgentApplicationId(UUID.randomUUID());
        mockAgentNotificationsProducer();
        when(agentIdServiceIdCache.get(agentId)).thenReturn(() -> CORE);

        clusterService.onAgentAppEvent(TenantId.SYS_TENANT_ID, agentId, agentAppEvent(ProcessingStartStatus.PENDING, applicationId));

        TransportProtos.AgentAppEventNotificationProto proto = capturedAgentAppEventProto();
        assertThat(proto.getDelivered()).isFalse();
        assertThat(proto.getCancelled()).isFalse();
        assertThat(new UUID(proto.getApplicationIdMSB(), proto.getApplicationIdLSB())).isEqualTo(applicationId.getId());
    }

    @Test
    public void testOnAgentAppEventCancelledCarriesTheCancelledFlag() {
        AgentId agentId = new AgentId(UUID.randomUUID());
        mockAgentNotificationsProducer();
        when(agentIdServiceIdCache.get(agentId)).thenReturn(() -> CORE);

        clusterService.onAgentAppEventCancelled(TenantId.SYS_TENANT_ID, agentId, agentAppEvent(ProcessingStartStatus.DELIVERED, null));

        TransportProtos.AgentAppEventNotificationProto proto = capturedAgentAppEventProto();
        assertThat(proto.getCancelled()).isTrue();
        assertThat(proto.getDelivered()).isFalse();
    }

    @Test
    public void testPushMsgToAgentBulkOpsSerializesStepInputs() {
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.AgentBulkOperationMsg>> producer = mock(TbQueueProducer.class);
        when(producerProvider.getTbAgentBulkOpsMsgProducer()).thenReturn(producer);

        AgentBulkAction bulkAction = new AgentBulkAction(new AgentBulkActionId(UUID.randomUUID()));
        bulkAction.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        bulkAction.setAgentProfileId(UUID.randomUUID());
        bulkAction.setApplicationProfileId(UUID.randomUUID());
        bulkAction.setActionType(AgentAppEventActionType.DELETE);

        UUID stepId = UUID.randomUUID();
        ComposeDownStepState stepState = new ComposeDownStepState();
        stepState.setRemoveVolumes(new StepField<>(true, true));
        BulkOperationRequest request = new BulkOperationRequest();
        request.setActionType(AgentAppEventActionType.DELETE);
        request.setStepInputs(Map.of(stepId, stepState));

        clusterService.pushMsgToAgentBulkOps(bulkAction, request);

        ArgumentCaptor<TbProtoQueueMsg<TransportProtos.AgentBulkOperationMsg>> captor = ArgumentCaptor.forClass(TbProtoQueueMsg.class);
        verify(producer).send(any(), captor.capture(), isNull());
        TransportProtos.AgentBulkOperationMsg msg = captor.getValue().getValue();
        assertThat(new UUID(msg.getTenantIdMSB(), msg.getTenantIdLSB())).isEqualTo(bulkAction.getTenantId().getId());
        assertThat(new UUID(msg.getBulkActionIdMSB(), msg.getBulkActionIdLSB())).isEqualTo(bulkAction.getId().getId());
        assertThat(msg.getActionType()).isEqualTo(AgentAppEventActionType.DELETE.name());

        Map<UUID, AgentAppStepState> decoded = JacksonUtil.fromString(msg.getStepInputs(), new TypeReference<>() { });
        assertThat(decoded.keySet()).isEqualTo(Set.of(stepId));
        assertThat(((ComposeDownStepState) decoded.get(stepId)).getRemoveVolumes().getValue()).isTrue();
    }

    @Test
    public void testPushMsgToAgentBulkOpsLeavesStepInputsUnsetWhenThereAreNone() {
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.AgentBulkOperationMsg>> producer = mock(TbQueueProducer.class);
        when(producerProvider.getTbAgentBulkOpsMsgProducer()).thenReturn(producer);

        AgentBulkAction bulkAction = new AgentBulkAction(new AgentBulkActionId(UUID.randomUUID()));
        bulkAction.setTenantId(TenantId.fromUUID(UUID.randomUUID()));
        bulkAction.setAgentProfileId(UUID.randomUUID());
        bulkAction.setApplicationProfileId(UUID.randomUUID());
        bulkAction.setActionType(AgentAppEventActionType.RESTART);

        BulkOperationRequest request = new BulkOperationRequest();
        request.setActionType(AgentAppEventActionType.RESTART);

        clusterService.pushMsgToAgentBulkOps(bulkAction, request);

        ArgumentCaptor<TbProtoQueueMsg<TransportProtos.AgentBulkOperationMsg>> captor = ArgumentCaptor.forClass(TbProtoQueueMsg.class);
        verify(producer).send(any(), captor.capture(), isNull());
        assertThat(captor.getValue().getValue().getStepInputs()).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToAgentNotificationMsg>> mockAgentNotificationsProducer() {
        TbQueueProducer<TbProtoQueueMsg<TransportProtos.ToAgentNotificationMsg>> producer = mock(TbQueueProducer.class);
        when(producerProvider.getTbAgentNotificationsMsgProducer()).thenReturn(producer);
        lenient().when(topicService.getAgentNotificationsTopic(any())).thenAnswer(invocation ->
                new TopicPartitionInfo("agent.notifications." + invocation.<String>getArgument(0), null, null, false));
        return producer;
    }

    @SuppressWarnings("unchecked")
    private TransportProtos.AgentAppEventNotificationProto capturedAgentAppEventProto() {
        ArgumentCaptor<TbProtoQueueMsg<TransportProtos.ToAgentNotificationMsg>> captor = ArgumentCaptor.forClass(TbProtoQueueMsg.class);
        verify(producerProvider.getTbAgentNotificationsMsgProducer()).send(any(), captor.capture(), isNull());
        return captor.getValue().getValue().getAgentAppEventNotification();
    }

    private AgentAppEvent agentAppEvent(ProcessingStartStatus startStatus, AgentApplicationId applicationId) {
        AgentAppEvent event = new AgentAppEvent(new AgentAppEventId(UUID.randomUUID()));
        event.setActionType(AgentAppEventActionType.AGENT_UPGRADE);
        event.setStartStatus(startStatus);
        event.setApplicationId(applicationId);
        return event;
    }

    protected Queue createTestQueue() {
        TenantId tenantId = TenantId.SYS_TENANT_ID;
        Queue queue = new Queue(new QueueId(UUID.randomUUID()));
        queue.setTenantId(tenantId);
        queue.setName(DataConstants.MAIN_QUEUE_NAME);
        queue.setTopic("main");
        queue.setPartitions(10);
        return queue;
    }

    @Test
    public void testGetRuleEngineProfileForUpdatedAndDeletedDevice() {
        DeviceId deviceId = new DeviceId(UUID.randomUUID());
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        DeviceProfileId deviceProfileId = new DeviceProfileId(UUID.randomUUID());

        Device device = new Device(deviceId);
        device.setDeviceProfileId(deviceProfileId);

        // device updated
        TbMsg tbMsg = TbMsg.newMsg().type(TbMsgType.ENTITY_UPDATED).build();
        ((DefaultTbClusterService) clusterService).getRuleEngineProfileForEntityOrElseNull(tenantId, deviceId, tbMsg);
        verify(deviceProfileCache, times(1)).get(tenantId, deviceId);

        // device deleted
        tbMsg = TbMsg.newMsg().type(TbMsgType.ENTITY_DELETED).data(JacksonUtil.toString(device)).build();
        ((DefaultTbClusterService) clusterService).getRuleEngineProfileForEntityOrElseNull(tenantId, deviceId, tbMsg);
        verify(deviceProfileCache, times(1)).get(tenantId, deviceProfileId);
    }

    @Test
    public void testGetRuleEngineProfileForUpdatedAndDeletedAsset() {
        AssetId assetId = new AssetId(UUID.randomUUID());
        TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
        AssetProfileId assetProfileId = new AssetProfileId(UUID.randomUUID());

        Asset asset = new Asset(assetId);
        asset.setAssetProfileId(assetProfileId);

        // asset updated
        TbMsg tbMsg = TbMsg.newMsg().type(TbMsgType.ENTITY_UPDATED).build();
        ((DefaultTbClusterService) clusterService).getRuleEngineProfileForEntityOrElseNull(tenantId, assetId, tbMsg);
        verify(assetProfileCache, times(1)).get(tenantId, assetId);

        // asset deleted
        tbMsg = TbMsg.newMsg().type(TbMsgType.ENTITY_DELETED).data(JacksonUtil.toString(asset)).build();
        ((DefaultTbClusterService) clusterService).getRuleEngineProfileForEntityOrElseNull(tenantId, assetId, tbMsg);
        verify(assetProfileCache, times(1)).get(tenantId, assetProfileId);
    }

}
