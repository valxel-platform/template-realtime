package com.valxel.service.config;

import com.valxel.service.audit.Actor;
import com.valxel.service.audit.Auditor;
import com.valxel.service.observability.Paths;
import com.valxel.service.security.AccessFile;
import com.valxel.service.security.AccessFileAuthorization;
import com.valxel.service.security.AccessPolicy;
import com.valxel.service.security.Callers;
import com.valxel.service.security.KeycloakAuthorities;
import com.valxel.service.security.OutboundProperties;
import com.valxel.service.security.OutboundTokens;
import com.valxel.service.security.SecurityProperties;
import com.valxel.service.security.TenantAccessPolicy;
import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.oauth2.server.resource.web.access.BearerTokenAccessDeniedHandler;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ResourceLoader;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Secure by default (see com.valxel.service.security): every API call needs a JWT from the
 * product's Keycloak realm issued for this API (APP_AUDIENCE), every endpoint is listed in
 * access.yaml with the permission it needs, and anything else is denied. Health probes stay open; metrics are on the internal
 * management port (MANAGEMENT_PORT), which no endpoint exposes. The only way to turn this off is
 * app.security.enabled=false, which the contract tests use; never set it in a deployed environment.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({SecurityProperties.class, OutboundProperties.class})
public class SecurityConfig {

    @Bean
    @ConditionalOnProperty(name = "app.security.enabled", havingValue = "true", matchIfMissing = true)
    SecurityFilterChain api(HttpSecurity http, Auditor auditor, Callers callers, SecurityProperties props,
                            AccessFile access) throws Exception {
        JwtAuthenticationConverter tokens = new JwtAuthenticationConverter();
        tokens.setJwtGrantedAuthoritiesConverter(new KeycloakAuthorities(props.audience()));
        // Refusals are on record (outcome denied) without waiting for the audit trail: a missing or
        // invalid token (401), and a token without the permission an URL needs (403).
        AuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
        AuthenticationEntryPoint unauthenticated = (request, response, ex) -> {
            auditor.recordQuietly("access.unauthenticated", Actor.user("anonymous"), "denied",
                    ex.getClass().getSimpleName(), Map.of("method", request.getMethod(),
                            "endpoint", Paths.withoutIds(request.getRequestURI())));
            bearer.commence(request, response, ex);
        };
        AccessDeniedHandler bearerDenied = new BearerTokenAccessDeniedHandler();
        AccessDeniedHandler denied = (request, response, ex) -> {
            auditor.recordQuietly("access.denied", callers.actor(SecurityContextHolder.getContext().getAuthentication()),
                    "denied", "not permitted", Map.of("method", request.getMethod(),
                            "endpoint", Paths.withoutIds(request.getRequestURI())));
            bearerDenied.handle(request, response, ex);
        };
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers("/api/**").access(new AccessFileAuthorization(access)) // access.yaml
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(tokens))
                        .authenticationEntryPoint(unauthenticated)
                        .accessDeniedHandler(denied))
                .exceptionHandling(e -> e.authenticationEntryPoint(unauthenticated).accessDeniedHandler(denied))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(csrf -> csrf.disable()) // stateless bearer-token API: no cookies to protect
                .build();
    }

    /**
     * Tokens from the product's realm, checked against its published keys (rotated keys are
     * picked up by kid), its issuer, their expiry and this product's audience: a token issued for
     * another product or client is refused.
     */
    @Bean
    @ConditionalOnProperty(name = "app.security.enabled", havingValue = "true", matchIfMissing = true)
    JwtDecoder jwtDecoder(SecurityProperties props) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withIssuerLocation(requireIssuer(props)).build();
        decoder.setJwtValidator(validator(props));
        return decoder;
    }

    static String requireIssuer(SecurityProperties props) {
        if (props.issuer().isBlank()) {
            throw new IllegalStateException("Set APP_ISSUER to the product's Keycloak realm, e.g. https://id.example.com/realms/emr");
        }
        if (props.audience().isBlank()) {
            throw new IllegalStateException("Set APP_AUDIENCE, e.g. emr-api: without it this service would "
                    + "accept tokens issued for any client of the realm");
        }
        return props.issuer();
    }

    static OAuth2TokenValidator<Jwt> validator(SecurityProperties props) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(props.issuer()),
                new JwtClaimValidator<Collection<String>>(
                        JwtClaimNames.AUD, aud -> aud != null && aud.contains(props.audience())));
    }

    @Bean
    @ConditionalOnProperty(name = "app.security.enabled", havingValue = "false")
    SecurityFilterChain open(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .csrf(csrf -> csrf.disable())
                .build();
    }

    /**
     * access.yaml, read and checked at start: a missing or malformed file stops the service rather
     * than leave an endpoint open. Its audience must be this service's (APP_AUDIENCE): the
     * permissions it names are this API's client roles in the realm.
     */
    @Bean
    @ConditionalOnProperty(name = "app.security.enabled", havingValue = "true", matchIfMissing = true)
    AccessFile accessFile(SecurityProperties props, ResourceLoader resources, OutboundProperties outbound)
            throws IOException {
        var file = resources.getResource(props.accessFile());
        if (!file.exists()) {
            throw new IllegalStateException("No access.yaml at " + props.accessFile()
                    + ": say who may call each endpoint (the HLD's Access section)");
        }
        AccessFile access = AccessFile.read(file.getInputStream());
        if (!access.audience().equals(props.audience())) {
            throw new IllegalStateException("access.yaml is for " + access.audience() + ", but APP_AUDIENCE is "
                    + props.audience() + ": the permissions would be read for the wrong API");
        }
        requireApprovedCalls(access, outbound);
        return access;
    }

    /** Every token exchange this service is set up for names an API access.yaml lets it call. */
    static void requireApprovedCalls(AccessFile access, OutboundProperties outbound) {
        if (outbound == null || outbound.targets() == null) {
            return;
        }
        outbound.targets().forEach((name, target) -> {
            if (target.mode() == OutboundProperties.Mode.EXCHANGE && !target.audience().isBlank()
                    && !access.calls().contains(target.audience())) {
                throw new IllegalStateException("app.outbound.targets." + name + " exchanges tokens for "
                        + target.audience() + ", which access.yaml's calls don't include");
            }
        });
    }

    @Bean
    Callers callers(SecurityProperties props) {
        return new Callers(props.tenantClaim());
    }

    @Bean
    @ConditionalOnMissingBean(AccessPolicy.class)
    AccessPolicy accessPolicy(Callers callers) {
        return new TenantAccessPolicy(callers);
    }

    @Bean
    OutboundTokens outboundTokens(OutboundProperties props) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        return new OutboundTokens(props, http, Clock.systemUTC());
    }

    /** @PreAuthorize where a product adds finer checks; off with security, so the contract tests reach the API. */
    @Configuration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @ConditionalOnProperty(name = "app.security.enabled", havingValue = "true", matchIfMissing = true)
    static class MethodSecurity {}
}
