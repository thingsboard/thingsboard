// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.housekeeper.processor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTask;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTaskType;
import org.thingsboard.server.common.data.id.DeviceId;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.common.msg.housekeeper.HousekeeperClient;
import org.thingsboard.server.dao.timeseries.TimeseriesService;
import org.thingsboard.server.queue.housekeeper.HousekeeperConfig;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class TelemetryDeletionTaskProcessorTest {

    private static final long MAX_ROWS = 100;

    @Mock
    private TimeseriesService timeseriesService;
    @Mock
    private HousekeeperClient housekeeperClient;

    private final HousekeeperConfig config = new HousekeeperConfig();
    private final TenantId tenantId = TenantId.fromUUID(UUID.randomUUID());
    private final DeviceId deviceId = new DeviceId(UUID.randomUUID());
    private final HousekeeperTask task = HousekeeperTask.deleteTelemetry(tenantId, deviceId);
    private TelemetryDeletionTaskProcessor processor;

    @BeforeEach
    public void setUp() {
        ReflectionTestUtils.setField(config, "telemetryBulkDeletionMaxRows", MAX_ROWS);
        disableTaskTypes();
        processor = new TelemetryDeletionTaskProcessor(timeseriesService, config);
        ReflectionTestUtils.setField(processor, "housekeeperClient", housekeeperClient);
    }

    @Test
    public void whenHistoryIsRemovedAtOnce_thenRemoveLatestAfterIt() throws Exception {
        when(timeseriesService.removeAllHistory(tenantId, deviceId, MAX_ROWS)).thenReturn(immediateFuture(true));
        when(timeseriesService.removeAllLatest(tenantId, deviceId)).thenReturn(immediateFuture(List.of("a")));

        processor.process(task);

        var inOrder = inOrder(timeseriesService);
        inOrder.verify(timeseriesService).removeAllHistory(tenantId, deviceId, MAX_ROWS);
        inOrder.verify(timeseriesService).removeAllLatest(tenantId, deviceId);
        verifyNoInteractions(housekeeperClient);
    }

    @Test
    public void whenHistoryCannotBeRemovedAtOnce_thenSubmitTasksPerKeyWithHistoryFirst() throws Exception {
        when(timeseriesService.removeAllHistory(tenantId, deviceId, MAX_ROWS)).thenReturn(immediateFuture(false));
        when(timeseriesService.findAllKeysByEntityIds(tenantId, List.of(deviceId))).thenReturn(List.of("a", "b"));
        when(housekeeperClient.submitTaskAsync(any())).thenReturn(CompletableFuture.completedFuture(null));

        processor.process(task);

        ArgumentCaptor<HousekeeperTask> tasks = ArgumentCaptor.forClass(HousekeeperTask.class);
        verify(housekeeperClient, times(4)).submitTaskAsync(tasks.capture());
        assertThat(tasks.getAllValues()).extracting(HousekeeperTask::getTaskType).containsExactly(
                HousekeeperTaskType.DELETE_TS_HISTORY, HousekeeperTaskType.DELETE_LATEST_TS,
                HousekeeperTaskType.DELETE_TS_HISTORY, HousekeeperTaskType.DELETE_LATEST_TS);
        verify(timeseriesService, never()).removeAllLatest(any(), any());
    }

    @Test
    public void whenTaskPerKeyIsNotAcceptedByQueue_thenFail() {
        when(timeseriesService.removeAllHistory(tenantId, deviceId, MAX_ROWS)).thenReturn(immediateFuture(false));
        when(timeseriesService.findAllKeysByEntityIds(tenantId, List.of(deviceId))).thenReturn(List.of("a"));
        when(housekeeperClient.submitTaskAsync(any()))
                .thenReturn(CompletableFuture.completedFuture(null))
                .thenReturn(CompletableFuture.failedFuture(new RuntimeException("Kafka is down")));

        assertThatThrownBy(() -> processor.process(task)).isInstanceOf(ExecutionException.class).hasRootCauseMessage("Kafka is down");
    }

    @Test
    public void whenHistoryRemovalFails_thenKeepLatest() {
        when(timeseriesService.removeAllHistory(tenantId, deviceId, MAX_ROWS)).thenReturn(immediateFailedFuture(new RuntimeException("DB is down")));

        assertThatThrownBy(() -> processor.process(task)).hasRootCauseMessage("DB is down");
        verify(timeseriesService, never()).removeAllLatest(any(), any());
    }

    @Test
    public void whenHistoryDeletionIsDisabled_thenRemoveOnlyLatest() throws Exception {
        disableTaskTypes(HousekeeperTaskType.DELETE_TS_HISTORY);
        when(timeseriesService.removeAllLatest(tenantId, deviceId)).thenReturn(immediateFuture(List.of("a")));

        processor.process(task);

        verify(timeseriesService).removeAllLatest(tenantId, deviceId);
        verify(timeseriesService, never()).removeAllHistory(any(), any(), anyLong());
    }

    @Test
    public void whenLatestDeletionIsDisabled_thenRemoveOnlyHistory() throws Exception {
        disableTaskTypes(HousekeeperTaskType.DELETE_LATEST_TS);
        when(timeseriesService.removeAllHistory(tenantId, deviceId, MAX_ROWS)).thenReturn(immediateFuture(true));

        processor.process(task);

        verify(timeseriesService, never()).removeAllLatest(any(), any());
    }

    private void disableTaskTypes(HousekeeperTaskType... types) {
        ReflectionTestUtils.setField(config, "disabledTaskTypes", Set.of(types));
    }

}
