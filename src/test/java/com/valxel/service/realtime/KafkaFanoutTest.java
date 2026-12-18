package com.valxel.service.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.valxel.service.events.EventsProperties;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.MockConsumer;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class KafkaFanoutTest {

    static final String TOPIC = "shop.orders-api.realtime.v1";
    static final TopicPartition P0 = new TopicPartition(TOPIC, 0);
    static final EventsProperties KAFKA = new EventsProperties("kafka", "kafka:9092", null, null, null,
            Map.of("security.protocol", "SASL_SSL"));

    static RealtimeProperties props(List<String> topics) {
        return new RealtimeProperties(topics, null, null, null, 5, 10, 10);
    }

    static String event(String id, String channel) {
        return """
                {"specversion":"1.0","id":"%s","source":"shop/orders-api","type":"valxel.realtime.message.v1",
                 "data":{"channel":"%s","tenant":"t1","readers":["group:ops"],"payload":{"n":1}}}""".formatted(id, channel);
    }

    @Test
    void readsFromTheNewestMessageOnAndFansOut() {
        Subscribers subs = new Subscribers(props(List.of(TOPIC)));
        SubscribersTest.ListSink sink = new SubscribersTest.ListSink();
        subs.open("u-1", "t1", Set.of("group:ops"), Set.of("orders"), sink);
        MockConsumer<String, String> consumer = new MockConsumer<>("latest");
        consumer.updatePartitions(TOPIC, List.of(new PartitionInfo(TOPIC, 0, Node.noNode(), new Node[0], new Node[0])));
        consumer.updateEndOffsets(Map.of(P0, 5L));
        consumer.schedulePollTask(() -> {
            consumer.addRecord(new ConsumerRecord<>(TOPIC, 0, 5, "o-9", event("m-1", "orders")));
            consumer.addRecord(new ConsumerRecord<>(TOPIC, 0, 6, "o-9", "not json"));
            consumer.addRecord(new ConsumerRecord<>(TOPIC, 0, 7, "o-9", null));
        });
        KafkaFanout fanout = new KafkaFanout(KAFKA, props(List.of(TOPIC)), subs, new ObjectMapper(), () -> consumer);
        fanout.start();
        try {
            await().atMost(Duration.ofSeconds(5)).until(() -> sink.got.contains("m-1"));
            assertThat(fanout.isRunning()).isTrue();
            assertThat(consumer.assignment()).containsExactly(P0);
            assertThat(consumer.position(P0)).isGreaterThanOrEqualTo(5);
        } finally {
            fanout.stop();
        }
        assertThat(fanout.isRunning()).isFalse();
    }

    @Test
    void withNoKafkaOrNoTopicsItDoesntStart() {
        Subscribers subs = new Subscribers(props(List.of()));
        var noTopics = new KafkaFanout(KAFKA, props(List.of()), subs, new ObjectMapper());
        noTopics.start();
        assertThat(noTopics.isRunning()).isFalse();
        var noKafka = new KafkaFanout(new EventsProperties("log", "", null, null, null, null), props(List.of(TOPIC)),
                subs, new ObjectMapper());
        noKafka.start();
        assertThat(noKafka.isRunning()).isFalse();
        noKafka.stop();
    }

    @Test
    void theClientSettingsCarryTheProductsKafkaSecurity() {
        var config = KafkaFanout.config(KAFKA);
        assertThat(config).containsEntry(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "kafka:9092")
                .containsEntry("security.protocol", "SASL_SSL")
                .containsEntry(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
    }

    @Test
    void aMissingTopicIsLookedForAgainAndAFailureRetried() {
        Subscribers subs = new Subscribers(props(List.of(TOPIC)));
        int[] made = {0};
        KafkaFanout fanout = new KafkaFanout(KAFKA, props(List.of(TOPIC)), subs, new ObjectMapper(), () -> {
            made[0]++;
            MockConsumer<String, String> c = new MockConsumer<>("latest");
            if (made[0] == 1) {
                c.setPollException(new org.apache.kafka.common.KafkaException("down"));
                c.updatePartitions(TOPIC, List.of(new PartitionInfo(TOPIC, 0, Node.noNode(), new Node[0], new Node[0])));
                c.updateEndOffsets(Map.of(P0, 0L));
            }
            return c; // the second has no partitions: the topic isn't there yet
        });
        fanout.start();
        try {
            await().atMost(Duration.ofSeconds(15)).until(() -> made[0] >= 2);
        } finally {
            fanout.stop();
        }
    }
}
