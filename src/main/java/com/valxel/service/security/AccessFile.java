package com.valxel.service.security;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * access.yaml: who may call each endpoint of this service, as the product's design approved it
 * (G4, the HLD's Access section). The Valxel SDLC writes it with the code and fails the build when
 * it uses a permission the design didn't approve.
 *
 * <pre>
 * audience: emr-intake                   # this API's client in the product's realm
 * endpoints:
 *   GET /api/v1/intakes: intake.read     # a permission (&lt;area&gt;.&lt;verb&gt;), or public
 *   POST /api/v1/intakes: intake.write
 *   GET /api/v1/intakes/{id}: intake.read
 * calls: [emr-agentic]                   # APIs it may exchange a person's token for
 * </pre>
 *
 * <p>An endpoint missing from the file is refused, whatever the token holds: adding an endpoint
 * without saying who may call it can't open it.
 */
public final class AccessFile {

    private static final Pattern PERMISSION = Pattern.compile("[a-z][a-z0-9-]{0,30}\\.[a-z][a-z0-9-]{0,30}");
    private static final Pattern ENDPOINT = Pattern.compile("(GET|POST|PUT|PATCH|DELETE) (/\\S*)");
    private static final Set<String> NAMES = Set.of("audience", "endpoints", "calls");
    public static final String PUBLIC = "public";

    /** One endpoint: its method, its path template ({id} matches one segment) and its permission. */
    public record Entry(String method, String path, Pattern pattern, String permission) {

        boolean matches(String m, String p) {
            return method.equals(m) && pattern.matcher(p).matches();
        }

        public boolean isPublic() {
            return PUBLIC.equals(permission);
        }
    }

    private final String audience;
    private final List<Entry> endpoints;
    private final List<String> calls;

    private AccessFile(String audience, List<Entry> endpoints, List<String> calls) {
        this.audience = audience;
        this.endpoints = List.copyOf(endpoints);
        this.calls = List.copyOf(calls);
    }

    public String audience() {
        return audience;
    }

    public List<Entry> endpoints() {
        return endpoints;
    }

    public List<String> calls() {
        return calls;
    }

    /** The entry for this request, or none: the request is then refused. */
    public Optional<Entry> match(String method, String path) {
        String m = method.toUpperCase(Locale.ROOT);
        return endpoints.stream().filter(e -> e.matches(m, path)).findFirst();
    }

    /** Reads and checks the file; a file that can't be read or checked stops the service starting. */
    public static AccessFile read(InputStream in) throws IOException {
        Object raw;
        try (in) {
            raw = new Yaml(new SafeConstructor(new LoaderOptions())).load(in);
        }
        if (!(raw instanceof Map<?, ?> top)) {
            throw new IllegalStateException("access.yaml: expected audience, endpoints and calls");
        }
        for (Object key : top.keySet()) {
            if (!NAMES.contains(String.valueOf(key))) {
                throw new IllegalStateException("access.yaml: unknown key " + key);
            }
        }
        String audience = top.get("audience") == null ? "" : String.valueOf(top.get("audience")).strip();
        if (audience.isEmpty()) {
            throw new IllegalStateException("access.yaml: audience is missing");
        }
        // No endpoints is how a repo starts (its first feature adds them): every request is refused.
        if (!(top.get("endpoints") instanceof Map<?, ?> eps)) {
            throw new IllegalStateException("access.yaml: endpoints is a map of 'METHOD /path: permission'");
        }
        List<Entry> entries = new ArrayList<>();
        for (Map.Entry<?, ?> e : eps.entrySet()) {
            var m = ENDPOINT.matcher(String.valueOf(e.getKey()));
            String permission = String.valueOf(e.getValue()).strip();
            if (!m.matches()) {
                throw new IllegalStateException("access.yaml: '" + e.getKey() + "' isn't 'METHOD /path'");
            }
            if (!PUBLIC.equals(permission) && !PERMISSION.matcher(permission).matches()) {
                throw new IllegalStateException("access.yaml: " + e.getKey() + " needs '" + permission
                        + "': name a permission <area>.<verb>, or public");
            }
            entries.add(new Entry(m.group(1), m.group(2), template(m.group(2)), permission));
        }
        List<String> calls = new ArrayList<>();
        if (top.get("calls") instanceof Collection<?> cs) {
            cs.forEach(c -> calls.add(String.valueOf(c).strip()));
        } else if (top.get("calls") != null) {
            throw new IllegalStateException("access.yaml: calls is a list of audiences");
        }
        return new AccessFile(audience, entries, calls);
    }

    /** /api/v1/intakes/{id} → ^/api/v1/intakes/[^/]+$ ; everything else is literal. */
    static Pattern template(String path) {
        StringBuilder re = new StringBuilder("^");
        for (String part : path.split("(?=\\{)|(?<=\\})")) {
            re.append(part.startsWith("{") && part.endsWith("}") ? "[^/]+" : Pattern.quote(part));
        }
        return Pattern.compile(re.append('$').toString());
    }
}
