// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.queue.common.consumer;

import lombok.Builder;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.thingsboard.common.util.ThingsBoardThreadFactory;
import org.thingsboard.server.common.data.queue.QueueConfig;
import org.thingsboard.server.common.msg.queue.TopicPartitionInfo;
import org.thingsboard.server.queue.TbQueueConsumer;
import org.thingsboard.server.queue.TbQueueMsg;
import org.thingsboard.server.queue.common.consumer.TbQueueConsumerManagerTask.RetryFailedPartitionsTask;
import org.thingsboard.server.queue.common.consumer.TbQueueConsumerManagerTask.UpdateConfigTask;
import org.thingsboard.server.queue.common.consumer.TbQueueConsumerManagerTask.UpdatePartitionsTask;
import org.thingsboard.server.queue.common.consumer.TbQueueConsumerTask.ConsumerKey;
import org.thingsboard.server.queue.kafka.TbKafkaConsumerTemplate;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

@Slf4j
public class MainQueueConsumerManager<M extends TbQueueMsg, C extends QueueConfig> {

    @Getter
    protected final Object queueKey;
    @Getter
    protected C config;
    protected final MsgPackProcessor<M, C> msgPackProcessor;
    protected final BiFunction<C, TopicPartitionInfo, TbQueueConsumer<M>> consumerCreator;
    @Getter
    protected final ExecutorService consumerExecutor;
    @Getter
    protected final ScheduledExecutorService scheduler;
    @Getter
    protected final ExecutorService taskExecutor;
    protected final Consumer<Throwable> uncaughtErrorHandler;

    // partitions whose consumer could not be created are retried with this delay
    static final long FAILED_PARTITIONS_RETRY_DELAY_MS = 10_000;
    private final AtomicBoolean failedPartitionsRetryScheduled = new AtomicBoolean();

    private final java.util.Queue<TbQueueConsumerManagerTask> tasks = new ConcurrentLinkedQueue<>();
    private final ReentrantLock lock = new ReentrantLock();

    @Getter
    private volatile Set<TopicPartitionInfo> partitions;
    protected volatile ConsumerWrapper<M> consumerWrapper;
    protected volatile boolean stopped;

    @Builder
    public MainQueueConsumerManager(Object queueKey, C config,
                                    MsgPackProcessor<M, C> msgPackProcessor,
                                    BiFunction<C, TopicPartitionInfo, TbQueueConsumer<M>> consumerCreator,
                                    ExecutorService consumerExecutor,
                                    ScheduledExecutorService scheduler,
                                    ExecutorService taskExecutor,
                                    Consumer<Throwable> uncaughtErrorHandler) {
        this.queueKey = queueKey;
        this.config = config;
        this.msgPackProcessor = msgPackProcessor;
        this.consumerCreator = consumerCreator;
        this.consumerExecutor = consumerExecutor;
        this.scheduler = scheduler;
        this.taskExecutor = taskExecutor;
        this.uncaughtErrorHandler = uncaughtErrorHandler;
        if (config != null) {
            init(config);
        }
    }

    public void init(C config) {
        this.config = config;
        this.consumerWrapper = createConsumerWrapper(config);
        log.debug("[{}] Initialized consumer for queue: {}", queueKey, config);
    }

    protected ConsumerWrapper<M> createConsumerWrapper(C config) {
        if (config.isConsumerPerPartition()) {
            return new ConsumerPerPartitionWrapper();
        } else {
            return new SingleConsumerWrapper();
        }
    }

    public void update(C config) {
        addTask(new UpdateConfigTask(config));
    }

    public void update(Set<TopicPartitionInfo> partitions) {
        addTask(new UpdatePartitionsTask(partitions));
    }

    protected void addTask(TbQueueConsumerManagerTask todo) {
        if (stopped) {
            return;
        }
        tasks.add(todo);
        log.trace("[{}] Added task: {}", queueKey, todo);
        tryProcessTasks();
    }

    private void tryProcessTasks() {
        taskExecutor.submit(() -> {
            if (lock.tryLock()) {
                try {
                    C newConfig = null;
                    Set<TopicPartitionInfo> newPartitions = null;
                    boolean retryFailedPartitions = false;
                    while (!stopped) {
                        TbQueueConsumerManagerTask task = tasks.poll();
                        if (task == null) {
                            break;
                        }
                        log.trace("[{}] Processing task: {}", queueKey, task);

                        if (task instanceof UpdatePartitionsTask updatePartitionsTask) {
                            newPartitions = updatePartitionsTask.partitions();
                        } else if (task instanceof UpdateConfigTask updateConfigTask) {
                            newConfig = (C) updateConfigTask.config();
                        } else if (task instanceof RetryFailedPartitionsTask) {
                            retryFailedPartitions = true;
                        } else {
                            processTask(task);
                        }
                    }
                    if (stopped) {
                        return;
                    }
                    if (newConfig != null) {
                        doUpdate(newConfig);
                    }
                    if (newPartitions != null) {
                        doUpdate(newPartitions); // also retries previously failed partitions that are still assigned
                    } else if (retryFailedPartitions) {
                        consumerWrapper.retryFailedPartitions();
                    }
                } catch (Exception e) {
                    log.error("[{}] Failed to process tasks", queueKey, e);
                } finally {
                    lock.unlock();
                }
            } else {
                log.trace("[{}] Failed to acquire lock", queueKey);
                scheduler.schedule(this::tryProcessTasks, 1, TimeUnit.SECONDS);
            }
        });
    }

    protected void processTask(TbQueueConsumerManagerTask task) {
    }

    // without a retry, a partition whose consumer failed to be created is never consumed
    // until the next partition change event (or service restart), and its messages are eventually lost due to retention.
    protected void scheduleFailedPartitionsRetry() {
        if (stopped) {
            return;
        }
        if (scheduler == null) {
            log.error("[{}] Cannot schedule retry of failed partitions: no scheduler configured", queueKey);
            return;
        }
        if (failedPartitionsRetryScheduled.compareAndSet(false, true)) {
            scheduler.schedule(() -> {
                failedPartitionsRetryScheduled.set(false);
                addTask(new RetryFailedPartitionsTask());
            }, FAILED_PARTITIONS_RETRY_DELAY_MS, TimeUnit.MILLISECONDS);
        }
    }

    private void doUpdate(C newConfig) {
        log.info("[{}] Processing queue update: {}", queueKey, newConfig);
        var oldConfig = this.config;
        this.config = newConfig;
        if (log.isTraceEnabled()) {
            log.trace("[{}] Old queue configuration: {}", queueKey, oldConfig);
            log.trace("[{}] New queue configuration: {}", queueKey, newConfig);
        }

        if (oldConfig == null) {
            init(config);
        } else if (newConfig.isConsumerPerPartition() != oldConfig.isConsumerPerPartition()) {
            consumerWrapper.getConsumers().forEach(TbQueueConsumerTask::initiateStop);
            consumerWrapper.getConsumers().forEach(TbQueueConsumerTask::awaitCompletion);

            init(config);
            if (partitions != null) {
                doUpdate(partitions); // even if partitions number was changed, there can be no partition change event
            }
        } else {
            log.trace("[{}] Silently applied new config, because consumer-per-partition not changed", queueKey);
            // do nothing, because partitions change (if they changed) will be handled on PartitionChangeEvent,
            // and changes to other config values will be picked up by consumer on the fly,
            // and queue topic and name are immutable
        }
    }

    private void doUpdate(Set<TopicPartitionInfo> partitions) {
        this.partitions = partitions;
        consumerWrapper.updatePartitions(partitions);
    }

    private void launchConsumer(TbQueueConsumerTask<M> consumerTask) {
        log.info("[{}] Launching consumer", consumerTask.getKey());
        Future<?> consumerLoop = consumerExecutor.submit(() -> {
            ThingsBoardThreadFactory.updateCurrentThreadName(consumerTask.getKey().toString());
            consumerLoop(consumerTask.getKey(), consumerTask.getConsumer());
            log.info("[{}] Consumer stopped", consumerTask.getKey());

            try {
                Runnable callback = consumerTask.getCallback();
                if (callback != null) {
                    callback.run();
                }
            } catch (Throwable t) {
                log.error("Failed to execute finish callback", t);
            }
        });
        consumerTask.setTask(consumerLoop);
    }

    private void consumerLoop(ConsumerKey consumerKey, TbQueueConsumer<M> consumer) {
        try {
            while (!stopped && !consumer.isStopped()) {
                try {
                    List<M> msgs = consumer.poll(config.getPollInterval());
                    if (msgs.isEmpty()) {
                        continue;
                    }
                    processMsgs(msgs, consumer, consumerKey, config);
                } catch (Exception e) {
                    if (!consumer.isStopped()) {
                        log.warn("Failed to process messages from queue", e);
                        try {
                            Thread.sleep(config.getPollInterval());
                        } catch (InterruptedException e2) {
                            log.trace("Failed to wait until the server has capacity to handle new requests", e2);
                        }
                    }
                }
            }
            if (consumer.isStopped()) {
                consumer.unsubscribe();
            }
        } catch (Throwable t) {
            log.error("Failure in consumer loop", t);
            if (uncaughtErrorHandler != null) {
                uncaughtErrorHandler.accept(t);
            }
            consumer.unsubscribe();
        }
    }

    protected void processMsgs(List<M> msgs, TbQueueConsumer<M> consumer, ConsumerKey consumerKey, C config) throws Exception {
        log.trace("Processing {} messages", msgs.size());
        msgPackProcessor.process(msgs, consumer, consumerKey, config);
        log.trace("Processed {} messages", msgs.size());
    }

    public void stop() {
        log.debug("[{}] Stopping consumers", queueKey);
        consumerWrapper.getConsumers().forEach(TbQueueConsumerTask::initiateStop);
        stopped = true;
    }

    public void awaitStop() {
        awaitStop(30);
    }

    private void awaitStop(int timeoutSec) {
        log.debug("[{}] Waiting for consumers to stop", queueKey);
        consumerWrapper.getConsumers().forEach(consumerTask -> consumerTask.awaitCompletion(timeoutSec));
        log.debug("[{}] Unsubscribed and stopped consumers", queueKey);
    }

    public interface MsgPackProcessor<M extends TbQueueMsg, C extends QueueConfig> {
        void process(List<M> msgs, TbQueueConsumer<M> consumer, ConsumerKey consumerKey, C config) throws Exception;
    }

    public interface ConsumerWrapper<M extends TbQueueMsg> {

        void updatePartitions(Set<TopicPartitionInfo> partitions);

        Collection<TbQueueConsumerTask<M>> getConsumers();

        default void retryFailedPartitions() {
        }

    }

    class ConsumerPerPartitionWrapper implements ConsumerWrapper<M> {

        private final Map<TopicPartitionInfo, TbQueueConsumerTask<M>> consumers = new HashMap<>();
        // partitions whose consumer failed to start, with the parameters they were added with
        private final Map<TopicPartitionInfo, FailedPartition> failedPartitions = new HashMap<>();

        private record FailedPartition(Consumer<TopicPartitionInfo> onStop, Function<String, Long> startOffsetProvider) {}

        @Override
        public void updatePartitions(Set<TopicPartitionInfo> partitions) {
            Set<TopicPartitionInfo> addedPartitions = new HashSet<>(partitions);
            addedPartitions.removeAll(consumers.keySet());

            Set<TopicPartitionInfo> removedPartitions = new HashSet<>(consumers.keySet());
            removedPartitions.removeAll(partitions);

            // forget failed partitions that are no longer assigned; the assigned ones are part of addedPartitions
            failedPartitions.keySet().retainAll(partitions);

            log.info("[{}] Added partitions: {}, removed partitions: {}", queueKey, addedPartitions, removedPartitions);
            removePartitions(removedPartitions);
            addPartitions(addedPartitions, null, null);
        }

        @Override
        public void retryFailedPartitions() {
            if (failedPartitions.isEmpty()) {
                return;
            }
            log.info("[{}] Retrying to start consumers for partitions: {}", queueKey, failedPartitions.keySet());
            new HashMap<>(failedPartitions).forEach((tpi, failed) -> {
                if (!consumers.containsKey(tpi)) {
                    addPartitions(Set.of(tpi), failed.onStop(), failed.startOffsetProvider());
                } else {
                    failedPartitions.remove(tpi);
                }
            });
        }

        protected void removePartitions(Set<TopicPartitionInfo> removedPartitions) {
            failedPartitions.keySet().removeAll(removedPartitions);
            removedPartitions.forEach((tpi) -> Optional.ofNullable(consumers.get(tpi)).ifPresent(TbQueueConsumerTask::initiateStop));
            removedPartitions.forEach((tpi) -> Optional.ofNullable(consumers.remove(tpi)).ifPresent(TbQueueConsumerTask::awaitCompletion));
        }

        protected void addPartitions(Set<TopicPartitionInfo> partitions, Consumer<TopicPartitionInfo> onStop, Function<String, Long> startOffsetProvider) {
            partitions.forEach(tpi -> {
                // when updatePartitions re-adds a previously failed partition, keep its original parameters
                FailedPartition failed = failedPartitions.get(tpi);
                Consumer<TopicPartitionInfo> tpiOnStop = onStop == null && failed != null ? failed.onStop() : onStop;
                Function<String, Long> tpiStartOffsetProvider = startOffsetProvider == null && failed != null ? failed.startOffsetProvider() : startOffsetProvider;

                ConsumerKey key = new ConsumerKey(queueKey, tpi);
                Runnable callback = tpiOnStop != null ? () -> tpiOnStop.accept(tpi) : null;

                TbQueueConsumerTask<M> consumer = new TbQueueConsumerTask<>(key, () -> {
                    TbQueueConsumer<M> queueConsumer = consumerCreator.apply(config, tpi);
                    if (tpiStartOffsetProvider != null && queueConsumer instanceof TbKafkaConsumerTemplate<M> kafkaConsumer) {
                        kafkaConsumer.setStartOffsetProvider(tpiStartOffsetProvider);
                    }
                    return queueConsumer;
                }, callback);
                // the consumer is created lazily on subscribe and its creation may fail
                // (e.g. "No resolvable bootstrap urls" while DNS is unavailable). Register the partition only
                // after the consumer is created, so a failed partition is not mistaken for a running one, and retry it.
                try {
                    consumer.subscribe(Set.of(tpi));
                } catch (Throwable t) {
                    log.error("[{}] Failed to create consumer for partition {}, will retry in {} ms", queueKey, tpi, FAILED_PARTITIONS_RETRY_DELAY_MS, t);
                    failedPartitions.put(tpi, new FailedPartition(tpiOnStop, tpiStartOffsetProvider));
                    scheduleFailedPartitionsRetry();
                    return;
                }
                if (failedPartitions.remove(tpi) != null) {
                    log.info("[{}] Consumer for previously failed partition {} created", queueKey, tpi);
                }
                consumers.put(tpi, consumer);
                launchConsumer(consumer);
            });
        }

        @Override
        public Collection<TbQueueConsumerTask<M>> getConsumers() {
            return consumers.values();
        }

    }

    class SingleConsumerWrapper implements ConsumerWrapper<M> {

        private TbQueueConsumerTask<M> consumer;
        private Set<TopicPartitionInfo> failedPartitions;

        @Override
        public void updatePartitions(Set<TopicPartitionInfo> partitions) {
            log.info("[{}] New partitions: {}", queueKey, partitions);
            failedPartitions = null;
            if (partitions.isEmpty()) {
                if (consumer != null && consumer.isRunning()) {
                    consumer.initiateStop();
                    consumer.awaitCompletion();
                }
                consumer = null;
                return;
            }

            if (consumer == null) {
                consumer = new TbQueueConsumerTask<>(new ConsumerKey(queueKey, null), () -> consumerCreator.apply(config, null), null); // no partitionId passed
            }
            // the consumer is created lazily on subscribe and its creation may fail; retry instead of staying idle
            try {
                consumer.subscribe(partitions);
            } catch (Throwable t) {
                log.error("[{}] Failed to create consumer for partitions {}, will retry in {} ms", queueKey, partitions, FAILED_PARTITIONS_RETRY_DELAY_MS, t);
                if (!consumer.isRunning()) {
                    // drop the task whose consumer was never created, as the per-partition wrapper does: otherwise
                    // stop() or a consumerPerPartition toggle would run its creator again via getConsumer().
                    // The retry builds a fresh task
                    consumer = null;
                }
                failedPartitions = partitions;
                scheduleFailedPartitionsRetry();
                return;
            }
            if (!consumer.isRunning()) {
                launchConsumer(consumer);
            }
        }

        @Override
        public void retryFailedPartitions() {
            if (failedPartitions != null) {
                log.info("[{}] Retrying to start consumer for partitions: {}", queueKey, failedPartitions);
                updatePartitions(failedPartitions);
            }
        }

        @Override
        public Collection<TbQueueConsumerTask<M>> getConsumers() {
            if (consumer == null) {
                return Collections.emptyList();
            }
            return List.of(consumer);
        }

    }

}
