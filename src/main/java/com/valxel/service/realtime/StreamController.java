package com.valxel.service.realtime;

import com.valxel.service.audit.Auditor;
import com.valxel.service.config.InvalidRequestException;
import com.valxel.service.flags.Flags;
import com.valxel.service.outcomes.ProductEvents;
import com.valxel.service.security.Callers;
import java.io.IOException;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * GET /api/v1/stream?channels=a,b: Server-Sent Events, each a {@code message} event whose data is the
 * message's payload. The one hand-written mapping in this service: generated interfaces answer whole
 * responses and can't stream (api/openapi.yaml still describes it).
 *
 * <p>Who sees what: a message reaches a stream following its channel only in the caller's tenant
 * and only if the caller holds one of its readers, as the token names them: {@code user:<sub>},
 * {@code group:<group>} for each of the token's groups, {@code role:<role>} for each realm role. A
 * stream ends when the caller's token expires, or after app.realtime.max-stream, whichever is
 * first; the client reconnects (through the BFF, which refreshes the token).
 */
@RestController
public class StreamController {

    private final Subscribers subscribers;
    private final RealtimeProperties props;
    private final Callers callers;
    private final Auditor auditor;
    private final Flags flags;
    private final String product;

    public StreamController(Subscribers subscribers, RealtimeProperties props, Callers callers, Auditor auditor,
            Flags flags, @Value("${app.audit.product:}") String product) {
        this.subscribers = subscribers;
        this.props = props;
        this.callers = callers;
        this.auditor = auditor;
        this.flags = flags;
        this.product = product == null || product.isBlank() ? "example" : product;
    }

    /** The product's flag for live updates: on in dev and staging, off in production until released. */
    public static String streamFlag(String product) {
        return product + ".realtime.stream";
    }

    @GetMapping(path = "/api/v1/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam("channels") String channels, Principal caller) {
        Set<String> wanted = channels(channels);
        String tenant = callers.tenant(caller);
        if (tenant == null || tenant.isBlank()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        String user = caller.getName();
        if (!flags.enabled(streamFlag(product), user)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        Duration lasts = lifetime(caller, Instant.now());
        SseEmitter emitter = new SseEmitter(lasts.toMillis());
        Subscribers.Subscription s = subscribers.open(user, tenant, principals(caller), wanted, sink(emitter));
        if (s == null) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS);
        }
        emitter.onCompletion(s::close);
        emitter.onTimeout(() -> {
            s.close();
            emitter.complete();
        });
        emitter.onError(e -> s.close());
        // Required: a stream nobody can account for doesn't open (the audit trail is down: 503).
        auditor.record("realtime.subscribe", callers.actor(caller), "channel", List.copyOf(wanted));
        ProductEvents.record("stream_opened", Map.of());
        return emitter;
    }

    Set<String> channels(String list) {
        Set<String> out = new LinkedHashSet<>(Arrays.stream(list.split(",")).map(String::strip).filter(c -> !c.isEmpty()).toList());
        if (out.isEmpty() || out.size() > props.maxChannels()) {
            throw new InvalidRequestException("channels: 1 to " + props.maxChannels() + ", comma-separated");
        }
        for (String c : out) {
            if (!Message.CHANNEL.matcher(c).matches()) {
                throw new InvalidRequestException("channels are lowercase names: letters, digits, . _ : -");
            }
        }
        return out;
    }

    /** Until the token expires, at most app.realtime.max-stream. */
    Duration lifetime(Principal caller, Instant now) {
        Duration max = props.maxStream();
        if (caller instanceof JwtAuthenticationToken t && t.getToken().getExpiresAt() != null) {
            Duration left = Duration.between(now, t.getToken().getExpiresAt());
            return left.compareTo(max) < 0 ? (left.isNegative() ? Duration.ZERO.plusSeconds(1) : left) : max;
        }
        return max;
    }

    static Set<String> principals(Principal caller) {
        Set<String> out = new LinkedHashSet<>();
        out.add("user:" + caller.getName());
        if (caller instanceof JwtAuthenticationToken t) {
            Map<String, Object> claims = t.getToken().getClaims();
            strings(claims.get("groups")).forEach(g -> out.add("group:" + g.replaceFirst("^/", "")));
            if (claims.get("realm_access") instanceof Map<?, ?> realm) {
                strings(realm.get("roles")).forEach(r -> out.add("role:" + r));
            }
        }
        return out;
    }

    private static List<String> strings(Object v) {
        return v instanceof Collection<?> c ? c.stream().map(String::valueOf).toList() : List.of();
    }

    private static Subscribers.Sink sink(SseEmitter emitter) {
        return new Subscribers.Sink() {
            @Override
            public void send(Message m) throws IOException {
                emitter.send(SseEmitter.event().id(m.id()).name("message").data(m.payload().toString(),
                        MediaType.APPLICATION_JSON));
            }

            @Override
            public void heartbeat() throws IOException {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            }

            @Override
            public void close() {
                emitter.complete();
            }
        };
    }
}
