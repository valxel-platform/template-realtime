package com.valxel.service.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MessageTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private Message parse(String data) {
        return Message.from(mapper.readTree("""
                {"specversion":"1.0","id":"m-1","source":"shop/orders-api","type":"valxel.realtime.message.v1","data":%s}"""
                .formatted(data)));
    }

    @Test
    void readsAMessage() {
        Message m = parse("{\"channel\":\"orders\",\"tenant\":\"t1\",\"readers\":[\"user:u-1\",\"group:ops\"],\"payload\":{\"n\":1}}");
        assertThat(m.channel()).isEqualTo("orders");
        assertThat(m.readers()).containsExactlyInAnyOrder("user:u-1", "group:ops");
        assertThat(m.visibleTo("t1", Set.of("group:ops"))).isTrue();
        assertThat(m.visibleTo("t2", Set.of("group:ops"))).isFalse();
        assertThat(m.visibleTo("t1", Set.of("user:u-2"))).isFalse();
    }

    @Test
    void skipsWhatItDoesntCarry() {
        assertThat(parse("{\"channel\":\"Orders!\",\"tenant\":\"t1\",\"readers\":[\"x\"],\"payload\":1}")).isNull();
        assertThat(parse("{\"channel\":\"orders\",\"tenant\":\"\",\"readers\":[\"x\"],\"payload\":1}")).isNull();
        assertThat(parse("{\"channel\":\"orders\",\"tenant\":\"t1\",\"readers\":[],\"payload\":1}")).isNull();
        assertThat(parse("{\"channel\":\"orders\",\"tenant\":\"t1\",\"readers\":[\"\"],\"payload\":1}")).isNull();
        assertThat(parse("{\"channel\":\"orders\",\"tenant\":\"t1\",\"readers\":[\"x\"]}")).isNull();
        assertThat(parse("{\"channel\":\"orders\",\"tenant\":\"t1\",\"readers\":[\"x\"],\"payload\":\"%s\"}"
                .formatted("x".repeat(Message.MAX_PAYLOAD)))).isNull();
        assertThat(Message.from(mapper.readTree("{\"id\":\"m-1\",\"type\":\"other.v1\",\"data\":{}}"))).isNull();
    }
}
