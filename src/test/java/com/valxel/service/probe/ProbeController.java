package com.valxel.service.probe;

import com.valxel.service.security.AccessPolicy;
import com.valxel.service.security.Action;
import com.valxel.service.security.Callers;
import com.valxel.service.security.Resource;
import java.security.Principal;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * A test-only endpoint the platform's own tests call (security, metrics), so they keep working in a
 * repo made from this template, which starts without the example feature (.valxel/examples.yaml).
 * A read, and a write that needs the caller's tenant.
 */
@RestController
@RequestMapping(path = "/api/v1/probes", produces = MediaType.APPLICATION_JSON_VALUE)
class ProbeController {

    private final Callers callers;
    private final AccessPolicy access;

    ProbeController(Callers callers, AccessPolicy access) {
        this.callers = callers;
        this.access = access;
    }

    @GetMapping
    Map<String, String> read(@RequestParam String name) {
        return Map.of("name", name);
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Map<String, String>> write(@PathVariable String id, @RequestBody Map<String, Object> body,
            Principal caller) {
        access.require(caller, new Resource("probe", id, callers.tenant(caller)), Action.WRITE);
        return ResponseEntity.accepted().body(Map.of("id", id));
    }
}
