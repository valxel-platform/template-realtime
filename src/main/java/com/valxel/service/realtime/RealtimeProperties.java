package com.valxel.service.realtime;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The gateway's settings (app.realtime.*).
 *
 * @param topics the Kafka topics whose messages it fans out
 * @param maxStream how long one stream lasts at most (it ends sooner when the caller's token expires); the client reconnects
 * @param heartbeat how often an idle stream gets a comment, so proxies keep it open
 * @param maxChannels channels one stream may follow
 * @param maxPerUser streams one person may hold open, across tabs and devices, on this replica
 * @param maxStreams streams this replica holds open in all
 * @param queue messages waiting for one slow client before its stream is closed
 */
@ConfigurationProperties("app.realtime")
public record RealtimeProperties(List<String> topics, Duration maxStream, Duration heartbeat, Integer maxChannels,
        Integer maxPerUser, Integer maxStreams, Integer queue) {

    public RealtimeProperties {
        topics = topics == null ? List.of() : List.copyOf(topics);
        maxStream = maxStream == null ? Duration.ofMinutes(30) : maxStream;
        heartbeat = heartbeat == null ? Duration.ofSeconds(25) : heartbeat;
        maxChannels = maxChannels == null ? 20 : maxChannels;
        maxPerUser = maxPerUser == null ? 5 : maxPerUser;
        maxStreams = maxStreams == null ? 2000 : maxStreams;
        queue = queue == null ? 256 : queue;
    }
}
