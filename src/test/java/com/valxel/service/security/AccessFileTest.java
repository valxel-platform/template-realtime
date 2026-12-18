package com.valxel.service.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** access.yaml: read strictly, matched exactly, and anything it doesn't list matches nothing. */
class AccessFileTest {

    private static AccessFile read(String yaml) throws IOException {
        return AccessFile.read(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
    }

    private static final String FILE = """
            audience: emr-intake
            endpoints:
              GET /api/v1/intakes: intake.read
              POST /api/v1/intakes: intake.write
              GET /api/v1/intakes/{id}: intake.read
              GET /api/v1/intakes/{id}/notes/{note}: intake.read
              GET /api/v1/status: public
            calls: [emr-agentic]
            """;

    @Test
    void matchesMethodAndPathTemplates() throws IOException {
        AccessFile f = read(FILE);
        assertThat(f.audience()).isEqualTo("emr-intake");
        assertThat(f.calls()).containsExactly("emr-agentic");
        assertThat(f.match("GET", "/api/v1/intakes").orElseThrow().permission()).isEqualTo("intake.read");
        assertThat(f.match("post", "/api/v1/intakes").orElseThrow().permission()).isEqualTo("intake.write");
        assertThat(f.match("GET", "/api/v1/intakes/i-1").orElseThrow().path()).isEqualTo("/api/v1/intakes/{id}");
        assertThat(f.match("GET", "/api/v1/intakes/i-1/notes/n-2")).isPresent();
        assertThat(f.match("GET", "/api/v1/status").orElseThrow().isPublic()).isTrue();
    }

    @Test
    void anythingUnlistedMatchesNothing() throws IOException {
        AccessFile f = read(FILE);
        assertThat(f.match("DELETE", "/api/v1/intakes/i-1")).isEmpty();          // another method
        assertThat(f.match("GET", "/api/v1/intakes/i-1/extra")).isEmpty();       // a longer path
        assertThat(f.match("GET", "/api/v1/intakes/")).isEmpty();                // an empty id
        assertThat(f.match("GET", "/api/v1/intakes/a/b")).isEmpty();             // {id} is one segment
        assertThat(f.match("GET", "/api/v1/intakesX")).isEmpty();                // a prefix isn't a match
        assertThat(f.match("GET", "/api/v1.intakes")).isEmpty();                 // dots are literal
    }

    @Test
    void aRepoStartsWithNoEndpointsAndRefusesEverything() throws Exception {
        assertThat(read("audience: a\nendpoints: {}").match("GET", "/api/v1/anything")).isEmpty();
    }

    @Test
    void refusesAFileThatCouldOpenSomethingByMistake() {
        assertThatThrownBy(() -> read("endpoints: {GET /a: x.read}")).hasMessageContaining("audience");
        assertThatThrownBy(() -> read("audience: a\nendpoints: [GET /a]")).hasMessageContaining("map");
        assertThatThrownBy(() -> read("audience: a\nendpoints: {GET /a: Admin}")).hasMessageContaining("<area>.<verb>");
        assertThatThrownBy(() -> read("audience: a\nendpoints: {FETCH /a: x.read}")).hasMessageContaining("METHOD /path");
        assertThatThrownBy(() -> read("audience: a\nendpoints: {GET /a: x.read}\nroles: [x]")).hasMessageContaining("unknown key");
        assertThatThrownBy(() -> read("audience: a\nendpoints: {GET /a: x.read}\ncalls: b")).hasMessageContaining("list");
        assertThatThrownBy(() -> read("- a")).hasMessageContaining("expected");
    }
}
