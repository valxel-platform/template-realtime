package com.valxel.service.realtime;

import com.valxel.service.events.EventsProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.databind.ObjectMapper;

/** The fan-out from Kafka and the heartbeats. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RealtimeProperties.class)
@EnableScheduling
public class RealtimeConfig {

    @Bean
    KafkaFanout kafkaFanout(EventsProperties kafka, RealtimeProperties props, Subscribers subscribers,
            ObjectMapper mapper) {
        return new KafkaFanout(kafka, props, subscribers, mapper);
    }

    @Bean
    Heartbeats heartbeats(Subscribers subscribers) {
        return new Heartbeats(subscribers);
    }

    /** A comment on every open stream now and then, so idle streams survive proxies. */
    public static class Heartbeats {
        private final Subscribers subscribers;

        Heartbeats(Subscribers subscribers) {
            this.subscribers = subscribers;
        }

        @Scheduled(fixedDelayString = "${app.realtime.heartbeat:PT25S}")
        public void beat() {
            subscribers.heartbeats();
        }
    }
}
