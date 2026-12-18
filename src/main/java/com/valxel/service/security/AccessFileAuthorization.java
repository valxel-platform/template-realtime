package com.valxel.service.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.function.Supplier;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Deny by default, from access.yaml: a request is let through only if its endpoint is listed and
 * the caller holds that endpoint's permission for this API ({@code PERM_<permission>}, from the
 * token's client roles for this audience: {@link KeycloakAuthorities}). An unlisted endpoint is
 * refused, and so is a permission held for another API.
 */
public final class AccessFileAuthorization implements AuthorizationManager<RequestAuthorizationContext> {

    private final AccessFile file;

    public AccessFileAuthorization(AccessFile file) {
        this.file = file;
    }

    @Override
    public AuthorizationResult authorize(Supplier<? extends Authentication> authentication,
                                         RequestAuthorizationContext context) {
        HttpServletRequest request = context.getRequest();
        String path = request.getRequestURI().substring(request.getContextPath().length());
        var entry = file.match(request.getMethod(), path);
        if (entry.isEmpty()) {
            return new AuthorizationDecision(false);
        }
        if (entry.get().isPublic()) {
            return new AuthorizationDecision(true);
        }
        Authentication caller = authentication.get();
        if (caller == null || !caller.isAuthenticated() || caller instanceof AnonymousAuthenticationToken) {
            return new AuthorizationDecision(false);
        }
        String needed = KeycloakAuthorities.PERMISSION_PREFIX + entry.get().permission();
        return new AuthorizationDecision(
                caller.getAuthorities().stream().anyMatch(a -> needed.equals(a.getAuthority())));
    }
}
