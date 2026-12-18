package com.valxel.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.valxel.service.security.AccessFile;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Deny by default (VX-17): access.yaml lists every endpoint of this service with the permission it
 * needs, and nothing that isn't one. An endpoint added without an entry would be refused at run
 * time; this fails the build first, so it can't ship unreachable or unexplained. An entry with no
 * endpoint is a permission the design approved for nothing: it fails too.
 */
@SpringBootTest
class EndpointPermissionsTest {

    @MockitoBean
    JwtDecoder jwtDecoder;

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;

    @Autowired
    AccessFile access;

    @Test
    void accessYamlListsExactlyTheEndpoints() {
        List<String> served = new ArrayList<>();
        mappings.getHandlerMethods().forEach((info, handler) -> {
            if (handler.getBeanType().getPackageName().startsWith("com.valxel.service")) {
                served.addAll(endpoints(info));
            }
        });
        assertThat(served).isNotEmpty();
        List<String> listed = access.endpoints().stream().map(e -> e.method() + " " + e.path()).toList();
        assertThat(served).as("endpoints missing from access.yaml").isSubsetOf(listed);
        assertThat(listed).as("access.yaml entries no endpoint serves").isSubsetOf(served);
    }

    private static List<String> endpoints(RequestMappingInfo info) {
        List<String> out = new ArrayList<>();
        for (var method : info.getMethodsCondition().getMethods()) {
            for (String path : info.getPatternValues()) {
                out.add(method.name() + " " + path);
            }
        }
        return out;
    }
}
