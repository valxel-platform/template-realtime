package com.valxel.service.probe;

import com.valxel.service.security.SecurityProperties;
import com.valxel.service.security.AccessFile;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ResourceLoader;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * In tests, access.yaml plus the probe's endpoints: the service's own file is still read and checked
 * (EndpointPermissionsTest compares it with what the service serves), and the probe is callable.
 */
@Configuration
class ProbeAccess {

    static final Map<String, String> ENDPOINTS = Map.of(
            "GET /api/v1/probes", "probes.read",
            "PUT /api/v1/probes/{id}", "probes.write");

    @Bean
    @Primary
    @ConditionalOnProperty(name = "app.security.enabled", havingValue = "true", matchIfMissing = true)
    AccessFile accessWithProbes(SecurityProperties props, ResourceLoader resources) throws IOException {
        Map<String, Object> file;
        try (InputStream in = resources.getResource(props.accessFile()).getInputStream()) {
            file = new LinkedHashMap<>(new Yaml(new SafeConstructor(new LoaderOptions())).load(in));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> endpoints = new LinkedHashMap<>((Map<String, Object>) file.get("endpoints"));
        endpoints.putAll(ENDPOINTS);
        file.put("endpoints", endpoints);
        String yaml = new Yaml(new DumperOptions()).dump(file);
        return AccessFile.read(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
    }
}
