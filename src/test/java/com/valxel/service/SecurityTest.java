package com.valxel.service;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import static org.mockito.AdditionalMatchers.and;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.verify;

import com.valxel.service.audit.AuditSink;
import com.valxel.service.security.KeycloakAuthorities;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

/**
 * The permission matrix of access.yaml, on the test-only probe (probe/ProbeController): no token 401; a token without the
 * endpoint's permission 403; the permission held for another API 403; an endpoint access.yaml
 * doesn't list 403 whatever the token holds; the right permission but no tenant 403 on a write;
 * the right permission and tenant gets through.
 */
@SpringBootTest
class SecurityTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    AuditSink auditSink;

    @Autowired
    WebApplicationContext context;

    private MockMvc mvc;

    private static final String BODY = "{\"name\":\"Ada\",\"message\":\"Hi\"}";

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void refusalsAreOnRecordWithoutWaiting() throws Exception {
        mvc.perform(get("/api/v1/probes").param("name", "Ada")).andExpect(status().isUnauthorized());
        verify(auditSink).publishAsync(anyString(), contains("\"action\":\"access.unauthenticated\""));
        mvc.perform(get("/api/v1/probes").param("name", "Ada").with(jwt())).andExpect(status().isForbidden());
        // Refused before any controller runs (access.yaml), and on record with the endpoint, ids masked.
        verify(auditSink).publishAsync(anyString(),
                and(contains("\"action\":\"access.denied\""), contains("\"endpoint\":\"/api/{id}/probes\"")));
    }

    @Test
    void refusesAnonymousApiCalls() throws Exception {
        mvc.perform(get("/api/v1/probes").param("name", "Ada")).andExpect(status().isUnauthorized());
    }

    private static final SimpleGrantedAuthority READ = new SimpleGrantedAuthority("PERM_probes.read");
    private static final SimpleGrantedAuthority WRITE = new SimpleGrantedAuthority("PERM_probes.write");

    /** A token as the product's realm issues it: the person's permissions as client roles, per API. */
    private static JwtRequestPostProcessor realmToken(String api, String... permissions) {
        return jwt().jwt(j -> j.claim("resource_access", Map.of(api, Map.of("roles", List.of(permissions)))))
                .authorities(new KeycloakAuthorities("template-api"));
    }

    @Test
    void needsTheEndpointsPermission() throws Exception {
        mvc.perform(get("/api/v1/probes").param("name", "Ada").with(jwt()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/probes").param("name", "Ada").with(jwt().authorities(READ)))
                .andExpect(status().isOk());
        mvc.perform(put("/api/v1/probes/p-1").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(jwt().authorities(READ)))
                .andExpect(status().isForbidden()); // read is not write
    }

    @Test
    void readsThePermissionFromThisApisClientRolesOnly() throws Exception {
        mvc.perform(get("/api/v1/probes").param("name", "Ada").with(realmToken("template-api", "probes.read")))
                .andExpect(status().isOk());
        // The same permission, held for another API of the product: not this one's.
        mvc.perform(get("/api/v1/probes").param("name", "Ada").with(realmToken("other-api", "probes.read")))
                .andExpect(status().isForbidden());
    }

    @Test
    void anEndpointMissingFromTheAccessFileIsRefused() throws Exception {
        // Listed: GET /api/v1/probes and PUT /api/v1/probes/{id}. Not listed: anything else.
        mvc.perform(delete("/api/v1/probes/p-1").with(jwt().authorities(READ, WRITE)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/probes/p-1").with(jwt().authorities(READ, WRITE)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v2/probes").with(jwt().authorities(READ, WRITE)))
                .andExpect(status().isForbidden());
    }

    @Test
    void scopesAloneNoLongerOpenAnEndpoint() throws Exception {
        mvc.perform(get("/api/v1/probes").param("name", "Ada")
                        .with(jwt().authorities(new SimpleGrantedAuthority("SCOPE_probes:read"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void aWriteNeedsTheCallersTenant() throws Exception {
        mvc.perform(put("/api/v1/probes/p-1").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(jwt().authorities(WRITE)))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/probes/p-1").contentType(MediaType.APPLICATION_JSON).content(BODY)
                        .with(jwt().jwt(j -> j.claim("organization", "clinic-1")).authorities(WRITE)))
                .andExpect(status().isAccepted());
    }

    @Test
    void anythingOutsideTheApiIsDenied() throws Exception {
        mvc.perform(get("/internal/debug").with(jwt())).andExpect(status().isForbidden());
    }
}
