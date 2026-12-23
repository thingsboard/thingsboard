// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.queue.common.consumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.thingsboard.server.common.data.queue.QueueConfig;
import org.thingsboard.server.common.msg.queue.TopicPartitionInfo;
import org.thingsboard.server.queue.TbQueueConsumer;
import org.thingsboard.server.queue.TbQueueMsg;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * a partition whose consumer could not be created (e.g. "No resolvable bootstrap urls" while cluster DNS
 * was unavailable) must not be registered as running, and its consumer creation must be retried.
 */
class MainQueueConsumerManagerFailedPartitionsTest {

    private static final TopicPartitionInfo P1 = tpi(1);
    private static final TopicPartitionInfo P2 = tpi(2);

    private final Map<Integer, AtomicInteger> failuresLeft = new ConcurrentHashMap<>();
    private final Map<Integer, AtomicInteger> creationAttempts = new ConcurrentHashMap<>();
    private final List<Runnable> scheduledRetries = new CopyOnWriteArrayList<>();
    private ExecutorService consumerExecutor;
    private ExecutorService taskExecutor;
    private ScheduledExecutorService scheduler;
    private MainQueueConsumerManager<TbQueueMsg, QueueConfig> manager;

    @BeforeEach
    void setUp() {
        consumerExecutor = Executors.newCachedThreadPool();
        taskExecutor = Executors.newSingleThreadExecutor();
        scheduler = mock(ScheduledExecutorService.class);
        when(scheduler.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenAnswer(inv -> {
            scheduledRetries.add(inv.getArgument(0));
            return null;
        });
    }

    @AfterEach
    void tearDown() {
        if (manager != null) {
            manager.stop();
            manager.awaitStop();
        }
        consumerExecutor.shutdownNow();
        taskExecutor.shutdownNow();
    }

    @Test
    void consumerPerPartition_failedPartitionIsNotRegisteredAndIsRetried() {
        failuresLeft.put(1, new AtomicInteger(1));
        manager = createManager(true);

        manager.update(Set.of(P1, P2));

        await().atMost(5, TimeUnit.SECONDS).until(() -> runningPartitions().equals(Set.of(2)));
        await().atMost(5, TimeUnit.SECONDS).until(() -> scheduledRetries.size() == 1);
        verify(scheduler).schedule(any(Runnable.class), eq(MainQueueConsumerManager.FAILED_PARTITIONS_RETRY_DELAY_MS), eq(TimeUnit.MILLISECONDS));

        runScheduledRetries();

        await().atMost(5, TimeUnit.SECONDS).until(() -> runningPartitions().equals(Set.of(1, 2)));
    }

    @Test
    void consumerPerPartition_failedPartitionIsRetriedUntilConsumerIsCreated() {
        failuresLeft.put(1, new AtomicInteger(2));
        manager = createManager(true);

        manager.update(Set.of(P1));
        await().atMost(5, TimeUnit.SECONDS).until(() -> scheduledRetries.size() == 1);

        runScheduledRetries(); // second failure, schedules another retry
        await().atMost(5, TimeUnit.SECONDS).until(() -> scheduledRetries.size() == 1);
        assertThat(runningPartitions()).isEmpty();

        runScheduledRetries();
        await().atMost(5, TimeUnit.SECONDS).until(() -> runningPartitions().equals(Set.of(1)));
    }

    @Test
    void consumerPerPartition_failedPartitionUnassignedBeforeRetryIsNotStarted() {
        failuresLeft.put(1, new AtomicInteger(1));
        manager = createManager(true);

        manager.update(Set.of(P1, P2));
        await().atMost(5, TimeUnit.SECONDS).until(() -> scheduledRetries.size() == 1);

        manager.update(Set.of(P2)); // P1 moved to another service
        // let the partition update finish before the retry runs: processed in one batch with it, the retry would be
        // skipped anyway, and the test would pass without the update dropping P1 from the failed partitions
        await().atMost(5, TimeUnit.SECONDS).until(() -> Set.of(P2).equals(manager.getPartitions()));
        awaitTasksProcessed();
        runScheduledRetries();

        await().pollDelay(300, TimeUnit.MILLISECONDS).atMost(5, TimeUnit.SECONDS)
                .until(() -> runningPartitions().equals(Set.of(2)));
        assertThat(creationAttempts.get(1).get()).isEqualTo(1); // no further creation attempt for P1
    }

    @Test
    void consumerPerPartition_partitionChangeRetriesFailedPartitionImmediately() {
        failuresLeft.put(1, new AtomicInteger(1));
        manager = createManager(true);

        manager.update(Set.of(P1));
        await().atMost(5, TimeUnit.SECONDS).until(() -> scheduledRetries.size() == 1);

        manager.update(Set.of(P1, P2));

        await().atMost(5, TimeUnit.SECONDS).until(() -> runningPartitions().equals(Set.of(1, 2)));
    }

    @Test
    void singleConsumer_failedCreationIsRetried() {
        failuresLeft.put(-1, new AtomicInteger(1));
        manager = createManager(false);

        manager.update(Set.of(P1, P2));
        await().atMost(5, TimeUnit.SECONDS).until(() -> scheduledRetries.size() == 1);
        assertThat(manager.consumerWrapper.getConsumers()).allMatch(task -> !task.isRunning());

        runScheduledRetries();

        await().atMost(5, TimeUnit.SECONDS).until(() -> manager.consumerWrapper.getConsumers().stream().anyMatch(TbQueueConsumerTask::isRunning));
    }

    @Test
    void singleConsumer_failedCreationIsNotKeptSoStopDoesNotCreateConsumer() {
        failuresLeft.put(-1, new AtomicInteger(1));
        manager = createManager(false);

        manager.update(Set.of(P1, P2));
        await().atMost(5, TimeUnit.SECONDS).until(() -> scheduledRetries.size() == 1);
        assertThat(manager.consumerWrapper.getConsumers()).isEmpty();

        manager.stop(); // must not run the consumer creator again
        assertThat(creationAttempts.get(-1).get()).isEqualTo(1);

        runScheduledRetries(); // the manager is stopped, so the retry does nothing
        await().pollDelay(300, TimeUnit.MILLISECONDS).atMost(5, TimeUnit.SECONDS)
                .until(() -> manager.consumerWrapper.getConsumers().isEmpty());
        assertThat(creationAttempts.get(-1).get()).isEqualTo(1);
    }

    @Test
    void noRetryIsScheduledWhenAllConsumersAreCreated() {
        manager = createManager(true);

        manager.update(Set.of(P1, P2));

        await().atMost(5, TimeUnit.SECONDS).until(() -> runningPartitions().equals(Set.of(1, 2)));
        verify(scheduler, never()).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class));
    }

    private MainQueueConsumerManager<TbQueueMsg, QueueConfig> createManager(boolean consumerPerPartition) {
        return MainQueueConsumerManager.<TbQueueMsg, QueueConfig>builder()
                .queueKey("test-queue")
                .config(QueueConfig.of(consumerPerPartition, 10))
                .msgPackProcessor((msgs, consumer, consumerKey, config) -> consumer.commit())
                .consumerCreator((config, tpi) -> {
                    int partition = tpi != null ? tpi.getPartition().orElse(-1) : -1;
                    creationAttempts.computeIfAbsent(partition, k -> new AtomicInteger()).incrementAndGet();
                    AtomicInteger left = failuresLeft.get(partition);
                    if (left != null && left.getAndUpdate(v -> Math.max(0, v - 1)) > 0) {
                        throw new IllegalStateException("No resolvable bootstrap urls given in bootstrap.servers");
                    }
                    return new IdleConsumer();
                })
                .consumerExecutor(consumerExecutor)
                .scheduler(scheduler)
                .taskExecutor(taskExecutor)
                .build();
    }

    // the task executor is single-threaded, so once a no-op submitted to it has run, every earlier batch is done
    private void awaitTasksProcessed() {
        try {
            taskExecutor.submit(() -> {}).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Task executor did not finish the pending tasks", e);
        }
    }

    private void runScheduledRetries() {
        List<Runnable> retries = List.copyOf(scheduledRetries);
        scheduledRetries.clear();
        retries.forEach(Runnable::run);
    }

    private Set<Integer> runningPartitions() {
        return manager.consumerWrapper.getConsumers().stream()
                .filter(TbQueueConsumerTask::isRunning)
                .map(task -> Optional.ofNullable(task.getKey().partition()).flatMap(TopicPartitionInfo::getPartition).orElse(-1))
                .collect(Collectors.toSet());
    }

    private static TopicPartitionInfo tpi(int partition) {
        return TopicPartitionInfo.builder().topic("tb_test").partition(partition).build();
    }

    private static class IdleConsumer implements TbQueueConsumer<TbQueueMsg> {

        private final AtomicBoolean stopped = new AtomicBoolean();
        private volatile Set<TopicPartitionInfo> partitions = Set.of();

        @Override
        public String getTopic() {
            return "tb_test";
        }

        @Override
        public void subscribe() {
        }

        @Override
        public void subscribe(Set<TopicPartitionInfo> partitions) {
            this.partitions = partitions;
        }

        @Override
        public void stop() {
            stopped.set(true);
        }

        @Override
        public void unsubscribe() {
        }

        @Override
        public List<TbQueueMsg> poll(long durationInMillis) {
            try {
                Thread.sleep(durationInMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.of();
        }

        @Override
        public void commit() {
        }

        @Override
        public boolean isStopped() {
            return stopped.get();
        }

        @Override
        public Set<TopicPartitionInfo> getPartitions() {
            return partitions;
        }

        @Override
        public List<String> getFullTopicNames() {
            return List.of("tb_test");
        }
    }

}
