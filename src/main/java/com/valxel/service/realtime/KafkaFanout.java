package com.valxel.service.realtime;

import com.valxel.service.events.EventsProperties;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads the realtime topics from their newest message on, on every replica (partitions assigned by
 * hand, no consumer group): each replica has its own streams, so each needs every message. Nothing is
 * stored or replayed: a client that was away refetches from the product's API.
 */
public class KafkaFanout implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(KafkaFanout.class);

    private final EventsProperties kafka;
    private final RealtimeProperties props;
    private final Subscribers subscribers;
    private final ObjectMapper mapper;
    private final Supplier<Consumer<String, String>> consumers;
    private volatile boolean running;
    private Thread thread;

    public KafkaFanout(EventsProperties kafka, RealtimeProperties props, Subscribers subscribers, ObjectMapper mapper) {
        this(kafka, props, subscribers, mapper, () -> new KafkaConsumer<>(config(kafka)));
    }

    KafkaFanout(EventsProperties kafka, RealtimeProperties props, Subscribers subscribers, ObjectMapper mapper,
            Supplier<Consumer<String, String>> consumers) {
        this.kafka = kafka;
        this.props = props;
        this.subscribers = subscribers;
        this.mapper = mapper;
        this.consumers = consumers;
    }

    static Properties config(EventsProperties kafka) {
        Properties p = new Properties();
        p.putAll(kafka.kafka()); // security.protocol, sasl.* (TLS for phi and payments)
        p.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.bootstrap());
        p.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false");
        p.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        p.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        return p;
    }

    @Override
    public void start() {
        if (kafka.bootstrap().isEmpty() || props.topics().isEmpty()) {
            log.info("no Kafka or no realtime topics (app.events.bootstrap, app.realtime.topics): nothing to fan out");
            return;
        }
        running = true;
        thread = Thread.ofVirtual().name("realtime-fanout").start(this::run);
    }

    private void run() {
        while (running) {
            try (Consumer<String, String> consumer = consumers.get()) {
                List<TopicPartition> partitions = props.topics().stream()
                        .flatMap(t -> Optional.ofNullable(consumer.partitionsFor(t)).orElse(List.of()).stream())
                        .map(p -> new TopicPartition(p.topic(), p.partition()))
                        .toList();
                if (partitions.isEmpty()) {
                    log.warn("none of the realtime topics exists yet; looking again in 5 s");
                    sleep();
                    continue;
                }
                consumer.assign(partitions);
                consumer.seekToEnd(partitions);
                log.info("fanning out {} partitions", partitions.size());
                while (running) {
                    for (ConsumerRecord<String, String> r : consumer.poll(Duration.ofSeconds(1))) {
                        fanOut(r.value());
                    }
                }
            } catch (RuntimeException e) {
                if (running) {
                    log.warn("Kafka read failed; retrying in 5 s: {}", e.getClass().getSimpleName());
                    sleep();
                }
            }
        }
    }

    /** One record: a message this gateway carries goes out; anything else is skipped (by its id only). */
    void fanOut(String value) {
        Message m;
        try {
            m = value == null ? null : Message.from(mapper.readTree(value));
        } catch (RuntimeException e) {
            m = null;
        }
        if (m == null) {
            log.warn("skipped a record that isn't a {} message", Message.TYPE);
            return;
        }
        subscribers.deliver(m);
    }

    private static void sleep() {
        try {
            Thread.sleep(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void stop() {
        running = false;
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }
}
