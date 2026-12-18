package com.valxel.service.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.valxel.service.audit.AuditSink;
import com.valxel.service.flags.Flags;
import com.valxel.service.security.KeycloakAuthorities;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/** The stream through the real security chain and access.yaml (Kafka off: messages delivered by hand). */
@SpringBootTest(properties = {"app.realtime.max-per-user=1", "app.audit.product=shop"})
class StreamControllerTest {

    @MockitoBean JwtDecoder jwtDecoder;
    @MockitoBean AuditSink auditSink;
    @MockitoBean Flags flags;
    @Autowired WebApplicationContext context;
    @Autowired Subscribers subscribers;
    @Autowired StreamController controller;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        when(flags.enabled(anyString(), anyString())).thenReturn(true);
    }

    /** A person of tenant t1 in group ops, allowed to open streams. */
    private static JwtRequestPostProcessor person(String sub, String... permissions) {
        return jwt().jwt(j -> j.subject(sub)
                        .claim("resource_access", Map.of("template-api", Map.of("roles", List.of(permissions))))
                        .claim("organization", Map.of("t1", Map.of()))
                        .claim("groups", List.of("/ops"))
                        .expiresAt(Instant.now().plusSeconds(600)))
                .authorities(new KeycloakAuthorities("template-api"));
    }

    @Test
    void aPermittedPersonGetsTheMessagesTheyMaySee() throws Exception {
        MvcResult stream = mvc.perform(get("/api/v1/stream").param("channels", "orders, billing")
                        .with(person("u-1", "realtime.subscribe")))
                .andExpect(request().asyncStarted()).andReturn();
        subscribers.deliver(SubscribersTest.message("m-1", "orders", "t1", "group:ops"));
        subscribers.deliver(SubscribersTest.message("m-2", "orders", "t1", "group:finance"));
        subscribers.deliver(SubscribersTest.message("m-3", "orders", "t2", "group:ops"));
        await().atMost(Duration.ofSeconds(5)).until(() -> stream.getResponse().getContentAsString().contains("id:m-1"));
        assertThat(stream.getResponse().getContentAsString()).contains("event:message").doesNotContain("m-2", "m-3");
        verify(auditSink).publish(anyString(), contains("\"action\":\"realtime.subscribe\""));
        verify(flags).enabled("shop.realtime.stream", "u-1");
        // The same person's second stream on this replica: over their share (max-per-user=1).
        mvc.perform(get("/api/v1/stream").param("channels", "orders").with(person("u-1", "realtime.subscribe")))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    void refusals() throws Exception {
        mvc.perform(get("/api/v1/stream").param("channels", "orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/stream").param("channels", "orders").with(person("u-2")))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/stream").param("channels", "Orders!").with(person("u-2", "realtime.subscribe")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/stream").param("channels", "a,b,c,d,e,f,g,h,i,j,k,l,m,n,o,p,q,r,s,t,u")
                        .with(person("u-2", "realtime.subscribe")))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/stream").param("channels", "orders").with(jwt().jwt(j -> j.subject("u-3"))
                        .authorities(new KeycloakAuthorities("template-api"))
                        .jwt(j -> j.claim("resource_access", Map.of("template-api", Map.of("roles", List.of("realtime.subscribe")))))))
                .andExpect(status().isForbidden()); // no tenant
        when(flags.enabled("shop.realtime.stream", "u-4")).thenReturn(false);
        mvc.perform(get("/api/v1/stream").param("channels", "orders").with(person("u-4", "realtime.subscribe")))
                .andExpect(status().isNotFound());
    }

    @Test
    void aStreamEndsWithItsToken() {
        Instant now = Instant.parse("2026-12-18T00:00:00Z");
        Principal soon = token(now.plusSeconds(120));
        Principal later = token(now.plusSeconds(7200));
        assertThat(controller.lifetime(soon, now)).isEqualTo(Duration.ofSeconds(120));
        assertThat(controller.lifetime(later, now)).isEqualTo(Duration.ofMinutes(30));
        assertThat(StreamController.principals(soon)).containsExactly("user:u-1", "group:ops", "role:nurse");
    }

    private static Principal token(Instant expires) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").subject("u-1").issuedAt(expires.minusSeconds(60))
                .expiresAt(expires).claim("groups", List.of("/ops"))
                .claim("realm_access", Map.of("roles", List.of("nurse"))).build();
        return new JwtAuthenticationToken(jwt, List.of());
    }

}
