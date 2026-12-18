package com.valxel.service.realtime;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The streams open on this replica, and delivery to them. Each stream has its own queue and its own
 * virtual thread writing to it, so one slow client never holds up another; a client that falls a
 * whole queue behind is disconnected (it reconnects and refetches).
 */
@Component
public class Subscribers {

    private static final Logger log = LoggerFactory.getLogger(Subscribers.class);

    /** Where a stream's events go: the HTTP response, or a list in tests. */
    public interface Sink {
        void send(Message message) throws IOException;

        void heartbeat() throws IOException;

        void close();
    }

    /** One open stream. */
    public final class Subscription {
        final String user;
        final String tenant;
        final Set<String> principals;
        final Set<String> channels;
        private final Sink sink;
        private final BlockingQueue<Message> queue;
        private final AtomicBoolean open = new AtomicBoolean(true);

        Subscription(String user, String tenant, Set<String> principals, Set<String> channels, Sink sink, int size) {
            this.user = user;
            this.tenant = tenant;
            this.principals = Set.copyOf(principals);
            this.channels = Set.copyOf(channels);
            this.sink = sink;
            this.queue = new ArrayBlockingQueue<>(size);
        }

        void offer(Message m) {
            if (open.get() && !queue.offer(m)) {
                log.info("stream closed: the client fell too far behind");
                close();
            }
        }

        private void drain() {
            try {
                while (open.get()) {
                    Message m = queue.take();
                    sink.send(m);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException e) {
                close(); // the client went away
            }
        }

        public void heartbeat() {
            try {
                sink.heartbeat();
            } catch (IOException | RuntimeException e) {
                close();
            }
        }

        public void close() {
            if (open.compareAndSet(true, false)) {
                streams.remove(this);
                Thread writer = writers.remove(this);
                if (writer != null) {
                    writer.interrupt();
                }
                sink.close();
            }
        }

        public boolean isOpen() {
            return open.get();
        }
    }

    private final Set<Subscription> streams = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<Subscription, Thread> writers = new ConcurrentHashMap<>();
    private final RealtimeProperties props;

    public Subscribers(RealtimeProperties props) {
        this.props = props;
    }

    /** A new stream, or null when this person, or this replica, has as many as it may. */
    public synchronized Subscription open(String user, String tenant, Set<String> principals, Set<String> channels,
            Sink sink) {
        long mine = streams.stream().filter(s -> s.user.equals(user)).count();
        if (streams.size() >= props.maxStreams() || mine >= props.maxPerUser()) {
            return null;
        }
        Subscription s = new Subscription(user, tenant, principals, channels, sink, props.queue());
        writers.put(s, Thread.ofVirtual().name("realtime-stream").start(s::drain));
        streams.add(s);
        return s;
    }

    /** To every stream that follows the channel and may see the message. */
    public void deliver(Message m) {
        for (Subscription s : streams) {
            if (s.channels.contains(m.channel()) && m.visibleTo(s.tenant, s.principals)) {
                s.offer(m);
            }
        }
    }

    public void heartbeats() {
        streams.forEach(Subscription::heartbeat);
    }

    public int open() {
        return streams.size();
    }
}
