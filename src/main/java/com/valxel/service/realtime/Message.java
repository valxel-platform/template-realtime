package com.valxel.service.realtime;

import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * One message to fan out, from a valxel.realtime.message.v1 CloudEvent: {channel, tenant, readers,
 * payload}. It reaches the streams following its channel, in its tenant, whose caller holds one of its
 * readers (principals: user:&lt;id&gt;, group:&lt;name&gt;, role:&lt;name&gt;).
 */
public record Message(String id, String channel, String tenant, Set<String> readers, JsonNode payload) {

    public static final String TYPE = "valxel.realtime.message.v1";
    static final Pattern CHANNEL = Pattern.compile("[a-z0-9][a-z0-9._:-]{0,127}");
    static final int MAX_PAYLOAD = 16 * 1024;

    /** The message in a CloudEvent, or null if it isn't one this gateway carries. */
    public static Message from(JsonNode event) {
        JsonNode data = event.path("data");
        if (!TYPE.equals(text(event.path("type"))) || !event.path("id").isString()) {
            return null;
        }
        String channel = text(data.path("channel"));
        String tenant = text(data.path("tenant"));
        JsonNode readers = data.path("readers");
        JsonNode payload = data.path("payload");
        if (!CHANNEL.matcher(channel).matches() || tenant.isBlank() || !readers.isArray() || readers.isEmpty()
                || payload.isMissingNode() || payload.toString().length() > MAX_PAYLOAD) {
            return null;
        }
        Set<String> who = new java.util.HashSet<>();
        readers.forEach(r -> {
            if (r.isString() && !r.asString().isBlank()) {
                who.add(r.asString());
            }
        });
        return who.isEmpty() ? null : new Message(event.path("id").asString(), channel, tenant, Set.copyOf(who), payload);
    }

    private static String text(JsonNode node) {
        return node.isString() ? node.asString() : "";
    }

    boolean visibleTo(String callerTenant, Set<String> principals) {
        return tenant.equals(callerTenant) && readers.stream().anyMatch(principals::contains);
    }
}
