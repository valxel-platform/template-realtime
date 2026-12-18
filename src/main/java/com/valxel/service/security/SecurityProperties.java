package com.valxel.service.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * app.security.*: enabled (only the contract tests turn it off), the realm that issues tokens,
 * the audience this service accepts (this API's client in the realm, e.g. emr-intake), the claim
 * naming the caller's tenant, and where access.yaml is (the copy built into the jar by default).
 */
@ConfigurationProperties("app.security")
public record SecurityProperties(Boolean enabled, String issuer, String audience, String tenantClaim,
                                 String accessFile) {

    public SecurityProperties {
        enabled = enabled == null || enabled;
        issuer = issuer == null ? "" : issuer.strip();
        audience = audience == null ? "" : audience.strip();
        tenantClaim = tenantClaim == null || tenantClaim.isBlank() ? "tenant" : tenantClaim.strip();
        accessFile = accessFile == null || accessFile.isBlank() ? "classpath:access.yaml" : accessFile.strip();
    }
}
