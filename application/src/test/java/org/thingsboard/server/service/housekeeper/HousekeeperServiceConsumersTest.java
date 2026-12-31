// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.housekeeper;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTask;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTaskType;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.msg.notification.NotificationRuleProcessor;
import org.thingsboard.server.gen.transport.TransportProtos.HousekeeperTaskProto;
import org.thingsboard.server.gen.transport.TransportProtos.ToHousekeeperServiceMsg;
import org.thingsboard.server.queue.TbQueueConsumer;
import org.thingsboard.server.queue.housekeeper.HousekeeperConfig;
import org.thingsboard.server.queue.provider.TbCoreQueueFactory;
import org.thingsboard.server.service.housekeeper.processor.HousekeeperTaskProcessor;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isA;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class HousekeeperServiceConsumersTest {

    private final HousekeeperConfig config = new HousekeeperConfig();
    private final HousekeeperReprocessingService reprocessingService = mock(HousekeeperReprocessingService.class);
    private final TbCoreQueueFactory queueFactory = mock(TbCoreQueueFactory.class);
    private final CountDownLatch release = new CountDownLatch(1);
    private final CountDownLatch processed = new CountDownLatch(1);
    private HousekeeperService service;

    @BeforeEach
    public void setUp() {
        ReflectionTestUtils.setField(config, "consumers", 3);
        ReflectionTestUtils.setField(config, "pollInterval", 10);
        ReflectionTestUtils.setField(config, "taskProcessingTimeout", 300);
        ReflectionTestUtils.setField(config, "maxReprocessingAttempts", 1);
        ReflectionTestUtils.setField(config, "disabledTaskTypes", Set.of());
        when(queueFactory.createHousekeeperMsgConsumer()).thenAnswer(invocation -> mock(TbQueueConsumer.class));
    }

    @AfterEach
    public void tearDown() {
        release.countDown();
        ReflectionTestUtils.invokeMethod(service, "stop");
    }

    @Test
    public void whenKafkaIsUsed_thenCreateConfiguredNumberOfConsumers() {
        createService();
        verify(queueFactory, times(3)).createHousekeeperMsgConsumer();
    }

    @Test
    public void whenInMemoryQueueIsUsed_thenCreateSingleConsumer() {
        ReflectionTestUtils.setField(config, "queueType", "in-memory");
        createService();
        verify(queueFactory, times(1)).createHousekeeperMsgConsumer();
    }

    @Test
    public void whenTimedOutTaskIgnoresInterruption_thenNextTaskIsStillProcessed() throws Exception {
        createService();
        ToHousekeeperServiceMsg stuckTask = toMsg(HousekeeperTask.deleteAttributes(TenantId.SYS_TENANT_ID, new DeviceId(UUID.randomUUID())));
        ToHousekeeperServiceMsg nextTask = toMsg(HousekeeperTask.deleteEvents(TenantId.SYS_TENANT_ID, new DeviceId(UUID.randomUUID())));

        service.processTask(stuckTask);
        verify(reprocessingService).submitForReprocessing(eq(stuckTask), isA(TimeoutException.class));

        service.processTask(nextTask);
        assertThat(processed.await(0, TimeUnit.SECONDS)).isTrue();
        verify(reprocessingService, never()).submitForReprocessing(eq(nextTask), any());
    }

    private void createService() {
        service = new HousekeeperService(config, reprocessingService, queueFactory, Optional.empty(), mock(NotificationRuleProcessor.class), List.of(
                processor(HousekeeperTaskType.DELETE_ATTRIBUTES, () -> awaitUninterruptibly(release)),
                processor(HousekeeperTaskType.DELETE_EVENTS, processed::countDown)));
    }

    private static HousekeeperTaskProcessor<HousekeeperTask> processor(HousekeeperTaskType type, Runnable action) {
        return new HousekeeperTaskProcessor<>() {
            @Override
            public void process(HousekeeperTask task) {
                action.run();
            }

            @Override
            public HousekeeperTaskType getTaskType() {
                return type;
            }
        };
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        while (latch.getCount() > 0) {
            try {
                latch.await();
            } catch (InterruptedException ignored) {
            }
        }
    }

    private static ToHousekeeperServiceMsg toMsg(HousekeeperTask task) {
        return ToHousekeeperServiceMsg.newBuilder()
                .setTask(HousekeeperTaskProto.newBuilder().setValue(JacksonUtil.toString(task)).setTs(task.getTs()))
                .build();
    }

}
