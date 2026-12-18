/**
 * Who may call this service, and what they may do (constitution VX-17).
 *
 * <p>Every request is checked three times, in this order:
 *
 * <ol>
 *   <li><b>Who</b>: a JWT from the product's Keycloak realm, signed by a key in its JWKS, not
 *       expired, and issued <em>for this product</em> ({@code aud} contains APP_AUDIENCE, e.g.
 *       {@code emr-api}). A token for another product or service is refused (401).
 *   <li><b>What</b>: {@code access.yaml} lists every endpoint with the permission it needs
 *       ({@link com.valxel.service.security.AccessFile}), as the product's design approved it. The
 *       caller must hold that permission <em>for this API</em>: the realm gives a person their
 *       permissions as this API's client roles ({@code resource_access.<APP_AUDIENCE>.roles}, read
 *       as {@code PERM_<permission>}). An endpoint missing from the file is refused, and
 *       {@code EndpointPermissionsTest} fails the build if the file and the endpoints differ.
 *       {@code @PreAuthorize} stays available for finer checks a product adds.
 *   <li><b>Which record</b>: {@link com.valxel.service.security.AccessPolicy} decides whether this
 *       caller may read or change this record. The default keeps tenants apart; plug in OpenFGA
 *       or OPA for relationship rules (a clinician and their patients).
 * </ol>
 *
 * <p>Inside the product, the calling service is proven by the mesh (Istio ambient mTLS) and the
 * user's token is forwarded. Calls to another product, a shared service or the most sensitive
 * services exchange it for a narrower token ({@link com.valxel.service.security.OutboundTokens}), and
 * only for an API access.yaml's {@code calls} names: the service won't start otherwise.
 */
package com.valxel.service.security;
