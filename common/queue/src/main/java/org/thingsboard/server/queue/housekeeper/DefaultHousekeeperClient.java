// SPDX-FileCopyrightText: Copyright The ThingsBoard Authors
// SPDX-FileCopyrightText: Modifications Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: Apache-2.0 AND BUSL-1.1
package org.thingsboard.server.queue.housekeeper;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.thingsboard.common.util.JacksonUtil;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTask;
import org.thingsboard.server.common.data.housekeeper.HousekeeperTaskType;
import org.thingsboard.server.common.msg.housekeeper.HousekeeperClient;
import org.thingsboard.server.common.msg.queue.TopicPartitionInfo;
import org.thingsboard.server.gen.transport.TransportProtos;
import org.thingsboard.server.gen.transport.TransportProtos.ToHousekeeperServiceMsg;
import org.thingsboard.server.queue.TbQueueCallback;
import org.thingsboard.server.queue.TbQueueMsgMetadata;
import org.thingsboard.server.queue.TbQueueProducer;
import org.thingsboard.server.queue.common.TbProtoQueueMsg;
import org.thingsboard.server.queue.provider.TbQueueProducerProvider;

import java.util.concurrent.CompletableFuture;

@Service
@Slf4j
public class DefaultHousekeeperClient implements HousekeeperClient {

    private final HousekeeperConfig config;
    private final TbQueueProducer<TbProtoQueueMsg<ToHousekeeperServiceMsg>> producer;
    private final TopicPartitionInfo submitTpi;

    public DefaultHousekeeperClient(HousekeeperConfig config,
                                    TbQueueProducerProvider producerProvider) {
        this.config = config;
        this.producer = producerProvider.getHousekeeperMsgProducer();
        this.submitTpi = TopicPartitionInfo.builder().topic(producer.getDefaultTopic()).build();
    }

    @Override
    public void submitTask(HousekeeperTask task) {
        submitTaskAsync(task);
    }

    @Override
    public CompletableFuture<Void> submitTaskAsync(HousekeeperTask task) {
        HousekeeperTaskType taskType = task.getTaskType();
        if (config.getDisabledTaskTypes().contains(taskType)) {
            log.trace("Task type {} is disabled, ignoring {}", taskType, task);
            return CompletableFuture.completedFuture(null);
        }

        log.debug("[{}][{}][{}] Submitting task: {}", task.getTenantId(), task.getEntityId().getEntityType(), task.getEntityId(), task);
        CompletableFuture<Void> future = new CompletableFuture<>();
        /*
         * using msg key as entity id so that msgs related to certain entity are pushed to same partition,
         * e.g. on tenant deletion (entity id is tenant id), we need to clean up tenant entities in certain order
         * */
        try {
            producer.send(submitTpi, new TbProtoQueueMsg<>(task.getEntityId().getId(), ToHousekeeperServiceMsg.newBuilder()
                    .setTask(TransportProtos.HousekeeperTaskProto.newBuilder()
                            .setValue(JacksonUtil.toString(task))
                            .setTs(task.getTs())
                            .setAttempt(0)
                            .build())
                    .build()), new TbQueueCallback() {
                @Override
                public void onSuccess(TbQueueMsgMetadata metadata) {
                    log.trace("Submitted Housekeeper task");
                    future.complete(null);
                }

                @Override
                public void onFailure(Throwable t) {
                    log.error("Failed to submit Housekeeper task", t);
                    future.completeExceptionally(t);
                }
            });
        } catch (Throwable t) {
            log.error("Failed to submit Housekeeper task {}", task, t);
            future.completeExceptionally(t);
        }
        return future;
    }

}
