# Authentication

Module: `platform-security` (`com.g33ry.platform.security.edge`).

## Why

Three deployment shapes need three different ways to turn a bearer token into a
verified claim — behind Cloudflare Access, behind a generic OIDC provider, or on a
developer's laptop with nothing behind it at all. Rather than three parallel security
chains that drift out of sync, spring-platform has **one** filter chain and swaps only
the piece that decodes and maps the token. Nothing downstream — controllers,
`@HasAuthority` checks, services — ever changes based on which edge is active.

## Concepts

```mermaid
sequenceDiagram
    participant Client
    participant Edge as Edge (JwtDecoder + BearerTokenResolver)
    participant Converter as ClaimsPrincipalConverter
    participant Directory as Your PrincipalDirectory
    participant Controller

    Client->>Edge: request + token (header varies by edge)
    Edge->>Edge: verify signature, issuer, audience
    alt token invalid
        Edge-->>Client: 401 (auth.unauthorized)
    end
    Edge->>Converter: verified Jwt
    Converter->>Directory: findHumanByEmail / findServiceClient
    alt not provisioned (null)
        Directory-->>Converter: null
        Converter-->>Client: 401 (auth.unauthorized)
    end
    Directory-->>Converter: AppPrincipal
    Converter->>Controller: AppAuthentication(AppPrincipal)
    Controller-->>Client: 200 (or 403 if @HasAuthority fails)
```

`AppPrincipal` (from `platform-core`) is what every layer downstream of the edge works
with — `subject`, `kind` (`HUMAN`/`SERVICE`), `authorities`, and an opaque `attributes`
map for anything project-specific (tenant id, region, ...). See
[`docs/concepts.md`](../concepts.md) for the full request lifecycle.

## Selecting an edge

```yaml
platform:
  security:
    edge: local   # or: cloudflare, oidc
```

There is no default. `EdgeConfigurationGuard` refuses to boot if `platform.security.edge`
is unset or unrecognized:

```
platform.security.edge must be set to one of: [cloudflare, oidc, local]
platform.security.edge="bogus" is not recognized - must be one of: [cloudflare, oidc, local]
```

## Browser via Cloudflare Access

```yaml
platform:
  security:
    edge: cloudflare
    access:
      team-domain: acme.cloudflareaccess.com
      aud-tag: <your Access application's Audience tag>
```

Cloudflare Access does **not** use `Authorization: Bearer`. It signs a JWT into the
`Cf-Access-Jwt-Assertion` header (and, for browser navigation, a `CF_Authorization`
cookie — deliberately **not** read by this library: a cookie-authenticated request is
one the browser sends cross-site, and this chain runs with CSRF disabled. A browser
front end reads the cookie itself and forwards it as the header). The decoder validates
the token's issuer (`https://{team-domain}`) against Access's own JWKS
(`{issuer}/cdn-cgi/access/certs`) and requires `aud-tag` in the token's `aud` claim.

Both properties are required when `edge=cloudflare` — a missing one throws
`IllegalArgumentException` naming the property, at bean-creation time.

**Human vs. service token**: not a separate header or audience check — distinguished by
claim shape. A human token carries an `email` claim; a Cloudflare Access **service
token** ("Application token") carries an empty `sub` and a `common_name` claim (the
client id) instead:

```kotlin
class CloudflareAccessPrincipalConverter(directory: PrincipalDirectory) : ClaimsPrincipalConverter(directory) {
    override fun extractPrincipal(jwt: Jwt, directory: PrincipalDirectory): AppPrincipal? = when {
        jwt.hasClaim("email") -> directory.findHumanByEmail(jwt.getClaimAsString("email"))
        jwt.hasClaim("common_name") -> directory.findServiceClient(jwt.getClaimAsString("common_name"))
        else -> null
    }
}
```

## SPA + OIDC bearer

```yaml
platform:
  security:
    edge: oidc
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: https://your-idp.example.com/
```

platform-security does **not** build a `JwtDecoder` for this edge — Spring Boot's own
resource-server auto-configuration does, from the standard
`spring.security.oauth2.resourceserver.jwt.issuer-uri` property. This edge adds only the
piece Boot can't know: how a verified `Jwt` maps to an `AppPrincipal`. The base
`ClaimsPrincipalConverter` reads the standard OIDC `sub` claim as a human email and
calls `findHumanByEmail` — there is no service-client branch for this edge. Standard
`Authorization: Bearer` header, standard `DefaultBearerTokenResolver`.

## Service-to-service tokens

- **Cloudflare**: mint an Access "service token" (an Application token) for the calling
  service; it authenticates through the same `Cf-Access-Jwt-Assertion` header pipeline,
  distinguished by claim shape (see above) and routed to `PrincipalDirectory.findServiceClient`.
- **OIDC**: use your IdP's client-credentials grant; the resulting bearer token's `sub`
  is still resolved via `findHumanByEmail` on this edge (no service-client path exists
  for OIDC in this library — if you need one, override `principalConverter` yourself).
- **Local**: `LocalTokenMinter.mintForService(clientId)` (see below).

## Local development

```yaml
platform:
  security:
    edge: local
spring:
  profiles:
    active: local
```

```kotlin
@Autowired lateinit var localTokenMinter: LocalTokenMinter

val token = localTokenMinter.mintForHuman("demo@example.com")
val serviceToken = localTokenMinter.mintForService("reporting-service")
```

```bash
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/greeting
```

`LocalTokenMinter` mints **real, signed JWTs** — RS256, against a committed,
worthless dev RSA key (`platform/security/dev/local-edge.jwk.json`, key id
`local-edge-dev-1`) — using the same claim shape Cloudflare Access produces (`email` for
a human, empty `sub` + `common_name` for a service client), so the local edge reuses
`CloudflareAccessPrincipalConverter` and every line downstream of the decoder runs
identically to production. This is not a bypass: it's the same seam, exercised with a
disposable key.

```kotlin
class LocalTokenMinter(private val signingKey: RSAKey, private val clock: Clock, private val issuer: String, private val audience: String) {
    fun mintForHuman(email: String, ttl: Duration = Duration.ofHours(1)): String
    fun mintForService(clientId: String, ttl: Duration = Duration.ofHours(1)): String
}
```

`issuer`/`audience` come from `platform.security.local.issuer` (default `local-edge`) /
`platform.security.local.audience` (default `local`).

### The profile guard — two independent layers

1. `LocalEdgeConfiguration` itself carries `@Profile("local | test")` — the bean simply
   doesn't exist outside those profiles.
2. `EdgeConfigurationGuard` runs in **every** profile and independently refuses to boot:

   ```
   platform.security.edge=local is only permitted with the 'local' or 'test' profile active - refusing to boot with active profiles [production]
   ```

Both exist so a copy-pasted local config can never reach production silently — the
committed dev key must never be reachable in a real deployment.

## `PrincipalDirectory` — you implement this

```kotlin
interface PrincipalDirectory {
    fun findHumanByEmail(email: String): AppPrincipal?
    fun findServiceClient(clientId: String): AppPrincipal?
}
```

This library **never provides an implementation** — it only calls yours with a verified
claim and renders whatever `AppPrincipal` comes back. The real implementation from
[`examples/single-tenant`](../../examples/single-tenant), hardcoded for the example but
otherwise no different in kind from a production app backed by a real user store:

<!-- include: examples/single-tenant/src/main/kotlin/com/g33ry/platform/examples/singletenant/InMemoryPrincipalDirectory.kt -->
```kotlin
package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.core.security.AppPrincipal
import com.g33ry.platform.core.security.PrincipalKind
import com.g33ry.platform.security.edge.PrincipalDirectory
import org.springframework.stereotype.Component

/**
 * A hardcoded directory for this example. A real app backs [PrincipalDirectory] with its
 * own user store — this library never looks permissions up itself, so this class is
 * entirely application code, no different in kind from what a production app writes.
 */
@Component
class InMemoryPrincipalDirectory : PrincipalDirectory {
    private val humans =
        mapOf(
            "demo@example.com" to
                AppPrincipal(
                    subject = "demo@example.com",
                    kind = PrincipalKind.HUMAN,
                    authorities =
                        setOf(
                            AppPermission.GREETING_READ.authority,
                            AppPermission.ORDERS_CHARGE.authority,
                            AppPermission.SETTINGS_MANAGE.authority,
                        ),
                ),
        )

    private val services =
        mapOf(
            "reporting-service" to
                AppPrincipal(
                    subject = "reporting-service",
                    kind = PrincipalKind.SERVICE,
                    authorities = setOf(AppPermission.GREETING_READ.authority),
                ),
        )

    override fun findHumanByEmail(email: String): AppPrincipal? = humans[email]

    override fun findServiceClient(clientId: String): AppPrincipal? = services[clientId]
}
```

**A `null` return means "authenticated at the edge, not provisioned in this
application"** — `ClaimsPrincipalConverter` throws `NotProvisionedException`, which
renders as `401` (`auth.unauthorized`) — not `403`. A caller who fails signature/issuer/
audience validation never reaches your directory at all.

No caching is done by the library — `PrincipalDirectory` is called once per
authenticated request (the chain is stateless, so there's no session to cache against).
If your lookup is expensive, cache inside your own implementation (e.g. a short-TTL
Caffeine cache keyed by subject) — just be mindful that a role/authority change then
takes up to your cache's TTL to take effect.

## ProblemDetail rendering

Both 401 and 403 render through the same [`Problems`](errors-and-problems.md) shape as
every other error:

```json
HTTP/1.1 401 Unauthorized
Content-Type: application/problem+json
{ "code": "auth.unauthorized", "detail": "Unauthorized", "timestamp": "..." }
```

```json
HTTP/1.1 403 Forbidden
Content-Type: application/problem+json
{ "code": "auth.forbidden", "detail": "Forbidden", "timestamp": "..." }
```

`401` covers: no token, invalid signature/issuer/audience, and "authenticated but not
provisioned." `403` covers: valid, provisioned, but missing the required authority (see
[Authorization](authorization.md)).

## Testing it

The real test from [`SingleTenantApplicationTest`](../../examples/single-tenant/src/test/kotlin/com/g33ry/platform/examples/singletenant/SingleTenantApplicationTest.kt):

<!-- include: examples/single-tenant/src/test/kotlin/com/g33ry/platform/examples/singletenant/SingleTenantApplicationTest.kt#L31-L41 -->
```kotlin
    @Test
    fun `boots and serves the greeting endpoint for an authorized principal`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val headers = HttpHeaders().apply { setBearerAuth(token) }

        val response =
            restTemplate.exchange("/api/v1/greeting", HttpMethod.GET, HttpEntity<Void>(headers), String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).contains("demo@example.com")
    }
```

The full working example, including the `@SpringBootTest`/`@Testcontainers` class
setup: [`examples/single-tenant`](../../examples/single-tenant) — see
[Worked example](../advanced.md#worked-example-walkthrough).

## Gotchas

- `NotProvisionedException` carries a `code = "auth.not_provisioned"` property, but the
  rendered `401` body always uses the generic `auth.unauthorized` code — the specific
  "not provisioned" reason is **not** currently surfaced to the client differently from
  any other authentication failure. Don't rely on the response body to distinguish "bad
  token" from "valid token, unknown caller"; check your own logs/directory instead.
- CORS is API-chain-wide, not per-endpoint — see
  [`platform.security.cors.*`](../reference/configuration.md#platformsecurity-platform-security)
  and [Authorization](authorization.md#cors) for the full property table.
- The local edge's committed key is checked into source control on purpose (it protects
  nothing) — never point `platform.security.edge=local` at a real deployment; the
  profile guard exists specifically to make that mistake loud.
