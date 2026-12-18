package com.valxel.service.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class SubscribersTest {

    static RealtimeProperties props(int perUser, int queue) {
        return new RealtimeProperties(List.of(), null, null, null, perUser, 10, queue);
    }

    static class ListSink implements Subscribers.Sink {
        final List<String> got = new CopyOnWriteArrayList<>();
        volatile boolean closed;
        volatile CountDownLatch gate; // when set, sending waits on it: a slow client

        @Override
        public void send(Message m) throws IOException {
            if (gate != null) {
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
            }
            got.add(m.id());
        }

        @Override
        public void heartbeat() {
            got.add("heartbeat");
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    static Message message(String id, String channel, String tenant, String... readers) {
        return new Message(id, channel, tenant, Set.of(readers), new ObjectMapper().readTree("{}"));
    }

    @Test
    void aMessageReachesOnlyTheStreamsThatMaySeeIt() {
        Subscribers subs = new Subscribers(props(5, 10));
        ListSink ops = new ListSink();
        ListSink other = new ListSink();
        ListSink elsewhere = new ListSink();
        subs.open("u-1", "t1", Set.of("user:u-1", "group:ops"), Set.of("orders"), ops);
        subs.open("u-2", "t1", Set.of("user:u-2"), Set.of("orders"), other);
        subs.open("u-3", "t2", Set.of("group:ops"), Set.of("orders"), elsewhere);
        subs.deliver(message("m-1", "orders", "t1", "group:ops"));
        subs.deliver(message("m-2", "billing", "t1", "group:ops"));
        await().atMost(Duration.ofSeconds(5)).until(() -> ops.got.contains("m-1"));
        assertThat(ops.got).containsExactly("m-1");
        assertThat(other.got).isEmpty();
        assertThat(elsewhere.got).isEmpty();
    }

    @Test
    void onePersonHoldsAtMostTheirShare() {
        Subscribers subs = new Subscribers(props(1, 10));
        assertThat(subs.open("u-1", "t1", Set.of("user:u-1"), Set.of("orders"), new ListSink())).isNotNull();
        assertThat(subs.open("u-1", "t1", Set.of("user:u-1"), Set.of("orders"), new ListSink())).isNull();
        assertThat(subs.open("u-2", "t1", Set.of("user:u-2"), Set.of("orders"), new ListSink())).isNotNull();
    }

    @Test
    void aClientThatFallsBehindIsDisconnectedAndOthersCarryOn() {
        Subscribers subs = new Subscribers(props(5, 2));
        ListSink slow = new ListSink();
        slow.gate = new CountDownLatch(1);
        ListSink fast = new ListSink();
        var s = subs.open("u-1", "t1", Set.of("user:u-1"), Set.of("orders"), slow);
        subs.open("u-2", "t1", Set.of("user:u-2"), Set.of("orders"), fast);
        for (int i = 0; i < 10; i++) {
            subs.deliver(message("m-" + i, "orders", "t1", "user:u-1", "user:u-2"));
            int sent = i + 1;
            await().atMost(Duration.ofSeconds(5)).until(() -> fast.got.size() == sent); // the fast one keeps up
        }
        assertThat(s.isOpen()).isFalse();
        assertThat(slow.closed).isTrue();
        assertThat(subs.open()).isEqualTo(1);
        slow.gate.countDown();
    }

    @Test
    void heartbeatsReachEveryStreamAndClosingTwiceIsHarmless() {
        Subscribers subs = new Subscribers(props(5, 10));
        ListSink sink = new ListSink();
        var s = subs.open("u-1", "t1", Set.of("user:u-1"), Set.of("orders"), sink);
        subs.heartbeats();
        assertThat(sink.got).containsExactly("heartbeat");
        s.close();
        s.close();
        assertThat(subs.open()).isZero();
    }
}
