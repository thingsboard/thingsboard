// SPDX-FileCopyrightText: Copyright ThingsBoard, Inc.
// SPDX-License-Identifier: BUSL-1.1
package org.thingsboard.server.service.housekeeper;

import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.awaitility.Awaitility;
import org.junit.AfterClass;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.util.TestSocketUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.thingsboard.server.common.data.id.TenantId;
import org.thingsboard.server.dao.service.DaoSqlTest;
import org.thingsboard.server.queue.discovery.TopicService;
import org.thingsboard.server.queue.kafka.KafkaAdmin;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@DaoSqlTest
@TestPropertySource(properties = {
        "queue.type=kafka",
        "queue.prefix=hk-test",
        "queue.core.housekeeper.consumers=4"
})
public class KafkaHousekeeperServiceTest extends HousekeeperServiceTest {

    private static GenericContainer<?> kafka;

    @Autowired
    private KafkaAdmin kafkaAdmin;
    @Autowired
    private TopicService topicService;

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        int port = TestSocketUtils.findAvailableTcpPort();
        kafka = new GenericContainer<>("apache/kafka:3.9.0")
                .withEnv("KAFKA_NODE_ID", "1")
                .withEnv("KAFKA_PROCESS_ROLES", "broker,controller")
                .withEnv("KAFKA_LISTENERS", "PLAINTEXT://:" + port + ",CONTROLLER://:9093")
                .withEnv("KAFKA_ADVERTISED_LISTENERS", "PLAINTEXT://localhost:" + port)
                .withEnv("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER")
                .withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "CONTROLLER:PLAINTEXT,PLAINTEXT:PLAINTEXT")
                .withEnv("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:9093")
                .withEnv("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1")
                .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0")
                .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1));
        kafka.setPortBindings(List.of(port + ":" + port));
        kafka.start();
        registry.add("queue.kafka.bootstrap.servers", () -> "localhost:" + port);
    }

    @AfterClass
    public static void stopKafka() {
        kafka.stop();
    }

    @Override
    protected void deleteTenant(TenantId tenantId) {
        super.deleteTenant(tenantId);
        awaitHousekeeperDrained();
    }

    // the base class checks the in-memory queue, which is always empty here, so tasks of one test would leak into the next one
    @Override
    protected void awaitHousekeeperDrained() {
        Awaitility.await("housekeeper drained").atMost(5, TimeUnit.MINUTES).during(300, TimeUnit.MILLISECONDS)
                .until(() -> getLag("tb_housekeeper", "monolith-housekeeper-consumer") == 0
                        && getLag("tb_housekeeper.reprocessing", "monolith-housekeeper-reprocessing-consumer") == 0);
    }

    private long getLag(String topic, String groupId) throws Exception {
        Admin client = kafkaAdmin.getClient();
        String topicName = topicService.buildTopicName(topic);
        Map<TopicPartition, OffsetSpec> partitions = client.describeTopics(List.of(topicName)).allTopicNames().get().get(topicName).partitions().stream()
                .collect(Collectors.toMap(partition -> new TopicPartition(topicName, partition.partition()), partition -> OffsetSpec.latest()));
        // committed offsets first: otherwise a task submitted in between could be missed
        Map<TopicPartition, OffsetAndMetadata> committedOffsets = kafkaAdmin.getConsumerGroupOffsets(topicService.buildTopicName(groupId));
        Map<TopicPartition, ListOffsetsResultInfo> endOffsets = client.listOffsets(partitions).all().get();
        return endOffsets.entrySet().stream()
                .mapToLong(entry -> {
                    OffsetAndMetadata committed = committedOffsets.get(entry.getKey());
                    return entry.getValue().offset() - (committed != null ? committed.offset() : 0);
                }).sum();
    }

}
