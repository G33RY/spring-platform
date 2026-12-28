# Choose an authentication edge

Module: `platform-security` (`hu.gergoimre.platform.security.edge`).

spring-platform has **one** filter chain and swaps only the piece that turns a bearer
token into a verified caller, so nothing downstream ever changes with the edge. The
[design ADR](../adr/0001-design.md#the-security-edge-is-a-converter-not-a-decoder-fork)
explains why.

On this page you'll pick an edge, see how a token becomes an `AppPrincipal`, implement
the `PrincipalDirectory` every edge needs, and test it. Each edge has its own setup page.

## How a token becomes a caller

### Verify the token

```mermaid
sequenceDiagram
    participant Client
    participant Edge as Edge (JwtDecoder + BearerTokenResolver)
    participant Converter as ClaimsPrincipalConverter

    Client->>Edge: request + token (header varies by edge)
    Edge->>Edge: verify signature, issuer, audience
    alt token invalid
        Edge-->>Client: 401 (auth.unauthorized)
    end
    Edge->>Converter: verified Jwt
```

### Find the caller

```mermaid
sequenceDiagram
    participant Converter as ClaimsPrincipalConverter
    participant Directory as Your PrincipalDirectory
    participant Controller
    participant Client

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
    edge: local   # or: cloudflare, oidc, composite
```

| Edge | Use it when | Token header | Setup |
| --- | --- | --- | --- |
| `cloudflare` | A browser app sits behind Cloudflare Access. | `Cf-Access-Jwt-Assertion` | [Cloudflare Access](auth-cloudflare.md) |
| `oidc` | A single-page app or API client signs in with an OIDC provider (Auth0, Keycloak, Entra). | `Authorization: Bearer` | [OIDC bearer tokens](auth-oidc.md) |
| `composite` | One deployment serves an Access-protected browser app *and* a Capacitor mobile app that can't present an Access cookie, so it signs in with a Google identity token. | `Cf-Access-Jwt-Assertion`, else `Authorization: Bearer` | [Cloudflare Access + Google mobile](auth-composite.md) |
| `local` | You develop or test on your laptop with no identity provider. | `Authorization: Bearer` | [Local development](auth-local.md) |

There is no default. `EdgeConfigurationGuard` refuses to boot if `platform.security.edge`
is unset or unrecognized. The edge guard's two messages:

```
platform.security.edge must be set to one of: [cloudflare, oidc, local, composite]
platform.security.edge="bogus" is not recognized - must be one of: [cloudflare, oidc, local, composite]
```

The edge, its guard and the filter chains exist only in a servlet web application, so a
non-web run of the same jar (a migrate-only job with
`spring.main.web-application-type=none`) needs no edge configured.

> [!CAUTION]
> A reactive (WebFlux) application refuses to start (`servletApplicationGuard`): the edge
> is built from servlet filters, so there it would secure nothing.

## Service-to-service tokens

- **Cloudflare**: mint an Access "service token" (an Application token) for the calling
  service; it authenticates through the same `Cf-Access-Jwt-Assertion` header pipeline,
  distinguished by claim shape (see [Cloudflare Access](auth-cloudflare.md#human-vs-service-token)) and routed to `PrincipalDirectory.findServiceClient`.
- **OIDC**: use your IdP's client-credentials grant; the resulting bearer token's `sub`
  is still resolved via `findHumanByEmail` on this edge (no service-client path exists
  for OIDC in this library — if you need one, override `principalConverter` yourself).
- **Local**: `LocalTokenMinter.mintForService(clientId)` (see [Local development](auth-local.md)).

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

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/InMemoryPrincipalDirectory.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import hu.gergoimre.platform.security.edge.PrincipalDirectory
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

> [!IMPORTANT]
> **A `null` return means "authenticated at the edge, not provisioned in this
> application"** — `ClaimsPrincipalConverter` throws `NotProvisionedException`, which
> renders as `401` (`auth.unauthorized`) — not `403`. A caller who fails signature/issuer/
> audience validation never reaches your directory at all.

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
WWW-Authenticate: Bearer
{ "code": "auth.unauthorized", "detail": "Unauthorized", "timestamp": "..." }
```

```json
HTTP/1.1 403 Forbidden
Content-Type: application/problem+json
{ "code": "auth.forbidden", "detail": "Forbidden", "timestamp": "..." }
```

`401` covers: no token, invalid signature/issuer/audience, and "authenticated but not
provisioned." Every 401 from the filter chain carries the challenge RFC 6750 asks for,
`WWW-Authenticate: Bearer`, with no `error` parameter, so the three cases still look the
same to a caller. `403` covers: valid, provisioned, but missing the required authority (see
[Authorization](authorization.md)).

## Testing it

The real test from [`SingleTenantApplicationTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/SingleTenantApplicationTest.kt):

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/SingleTenantApplicationTest.kt#L31-L45 -->
```kotlin
    @Test
    fun `boots and serves the greeting endpoint for an authorized principal`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")

        val response =
            client
                .get()
                .uri("/api/v1/greeting")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.OK)
        assertThat(response.responseBody).contains("demo@example.com")
    }
```

The full working example, including the `@SpringBootTest`/`@Testcontainers` class
setup: [`examples/single-tenant`](../../examples/single-tenant) — see
[Tour the two example apps](../tutorial/example-apps.md).

## Gotchas

- `NotProvisionedException` carries a `code = "auth.not_provisioned"` property, but the
  rendered `401` body always uses the generic `auth.unauthorized` code. The specific
  "not provisioned" reason is **not** currently surfaced to the client differently from
  any other authentication failure.
- So don't rely on the response body to distinguish "bad token" from "valid token,
  unknown caller"; check your own logs/directory instead.
- CORS is API-chain-wide, not per-endpoint — see
  [`platform.security.cors.*`](../reference/configuration.md#platformsecurity-platform-security)
  and [Configure the filter chains](security-chains.md#cors) for the full property table.
- The local edge's committed key is checked into source control on purpose (it protects
  nothing) — never point `platform.security.edge=local` at a real deployment; the
  profile guard exists specifically to make that mistake loud.

## Next steps

- [Protect endpoints with permissions](authorization.md): turn the caller's authorities
  into `@HasAuthority` checks.
- [Cloudflare Access](auth-cloudflare.md): set up the edge for a browser app behind
  Access.
- [Local development](auth-local.md): mint real dev tokens with `LocalTokenMinter`.
