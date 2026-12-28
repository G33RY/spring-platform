# Authentication

Module: `platform-security` (`hu.gergoimre.platform.security.edge`).

## Why

Four deployment shapes need four different ways to turn a bearer token into a
verified claim — behind Cloudflare Access, behind a generic OIDC provider, on a
developer's laptop with nothing behind it at all, or (the composite edge) behind Access
for a browser app while a Capacitor mobile app on the same deployment authenticates with
a Google identity token. Rather than parallel security chains that drift out of sync,
spring-platform has **one** filter chain and swaps only the piece that decodes and maps
the token. Nothing downstream — controllers, `@HasAuthority` checks, services — ever
changes based on which edge is active.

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
    edge: local   # or: cloudflare, oidc, composite
```

There is no default. `EdgeConfigurationGuard` refuses to boot if `platform.security.edge`
is unset or unrecognized. The edge, its guard and the filter chains exist only in a servlet
web application, so a non-web run of the same jar (a migrate-only job with
`spring.main.web-application-type=none`) needs no edge configured. A reactive (WebFlux)
application refuses to start (`servletApplicationGuard`): the edge is built from servlet
filters, so there it would secure nothing.

The edge guard's two messages:

```
platform.security.edge must be set to one of: [cloudflare, oidc, local, composite]
platform.security.edge="bogus" is not recognized - must be one of: [cloudflare, oidc, local, composite]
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
`Cf-Access-Jwt-Assertion` header. For a browser it also sets a `CF_Authorization`
cookie, which this library never reads — but the Access edge does: it validates the
cookie and adds the header to every request that carries it, including one a foreign
page makes the browser send. That is why the API chain runs a same-origin check by
default on this edge (see [Authorization](authorization.md#cross-site-requests)). The decoder validates
the token's issuer (`https://{team-domain}`) against Access's own JWKS
(`{issuer}/cdn-cgi/access/certs`) and requires `aud-tag` in the token's `aud` claim.

Both properties are required when `edge=cloudflare` — a missing one throws
`IllegalArgumentException` naming the property, at bean-creation time.

**Make Cloudflare the only way in.** The edge verifies the Access token on every
request, so reaching the origin directly authenticates no one. Still, lock the origin to
Cloudflare: run it behind a Cloudflare Tunnel (`cloudflared`) with no public port, or
accept only Cloudflare's IP ranges and turn on Authenticated Origin Pulls. Then a stolen
token can only be used through Cloudflare, where Access applies its policies again,
instead of directly against the origin until the token expires.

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
          audiences:
            - orders-api
```

platform-security does **not** build a `JwtDecoder` for this edge — Spring Boot's own
resource-server auto-configuration does, from the standard
`spring.security.oauth2.resourceserver.jwt.issuer-uri` property. This edge adds only the
piece Boot can't know: how a verified `Jwt` maps to an `AppPrincipal`. The base
`ClaimsPrincipalConverter` reads the standard OIDC `sub` claim as a human email and
calls `findHumanByEmail` — there is no service-client branch for this edge. Standard
`Authorization: Bearer` header, standard `DefaultBearerTokenResolver`.

**`audiences` is required.** One identity provider (an Auth0 tenant, a Keycloak realm, an
Entra tenant) issues tokens for many applications, all with the same issuer. Boot checks
a token's `aud` claim only when `spring.security.oauth2.resourceserver.jwt.audiences` is
set; without it, a token your provider issued to any other application would be
accepted here. With `edge: oidc` and no non-blank audience, the application refuses to
start, naming that property. Set it to the audience your provider puts in tokens for
this API (Auth0's API identifier, the Keycloak client id, the Entra application ID URI).

**`sub` is usually not an email.** Most providers put an opaque, stable user id in
`sub` (Auth0 `auth0|64f…`, Keycloak and Entra a UUID). `findHumanByEmail` then receives
that id, so either key your `PrincipalDirectory` on it, or override
`ClaimsPrincipalConverter.extractPrincipal` to read the claim your provider uses and
supply it in place of the edge's `principalConverter` bean (see
[Overriding beans](overriding-beans.md)). Read an `email` claim only if your provider
verifies it.

## Browser via Cloudflare Access, mobile via Google identity token

Selected by `platform.security.edge=composite`, provided by `CompositeEdgeConfiguration`.
`platform.security.google.audiences` is backed by the `GoogleIdentity` nested properties
class.

```yaml
platform:
  security:
    edge: composite
    access:
      team-domain: acme.cloudflareaccess.com
      aud-tag: <your Access application's Audience tag>
    google:
      audiences:
        - <web OAuth client id>.apps.googleusercontent.com
        - <mobile OAuth client id>.apps.googleusercontent.com
```

`platform.security.access.*` is optional under this edge. A deployment with no
Cloudflare Access in front of it at all omits `access.team-domain` (and `aud-tag`) and
authenticates Google tokens only:

```yaml
platform:
  security:
    edge: composite
    google:
      audiences:
        - <web OAuth client id>.apps.googleusercontent.com
        - <mobile OAuth client id>.apps.googleusercontent.com
```

With `access.team-domain` absent, no Cloudflare issuer is registered at all: an incoming
`Cf-Access-Jwt-Assertion` header routes to no decoder and is rejected as an unrecognized
issuer, never trusted unvalidated. If `access.team-domain` is set, `access.aud-tag` is
then required too - a half-configured Access refuses to boot rather than silently
running unvalidated. `google.audiences` is required either way.

**Your OAuth client must request the `email` (or `profile`) scope.** Google only
includes the `email` claim in an ID token when the client explicitly asks for it — this
is not automatic. A token minted without that scope is otherwise perfectly valid
(correctly signed, correct issuer, audience in `platform.security.google.audiences`) but
carries no `email` claim, so `CloudflareAccessPrincipalConverter` resolves it to no
principal at all: the caller gets the same `401 Unauthorized` as an entirely
unauthenticated request, with nothing in the response pointing at the cause (see
[`docs/troubleshooting.md`](../troubleshooting.md#401-unauthorized-code-authunauthorized)).
Configure the mobile OAuth client's scopes to include `email` before wiring up composite
auth.

**Why this exists**: a Capacitor mobile WebView loads from `localhost`, so every API call
is cross-origin, and iOS refuses cross-domain cookies regardless of what the server
permits — there is no reliable way for a Capacitor app to present a Cloudflare Access
cookie, and Access has no non-browser per-user flow (its service tokens identify the
machine, not the user). Meanwhile `platform.security.edge` is a single value — one
deployment, one edge. The composite edge lets one deployment serve both: an
Access-protected browser app and a Capacitor app authenticating with a Google-issued
identity token, both resolving to the same person.

On each request:

1. If the `Cf-Access-Jwt-Assertion` header is present and `access.team-domain` is
   configured, it is validated exactly as the `cloudflare` edge validates it (same
   issuer/JWKS/audience checks), by reusing `CloudflareAccessConfiguration`'s own
   decoder. If `access.team-domain` is not configured, the header is rejected instead
   (see above) and step 2 is never reached for that request.
2. Otherwise, if a standard `Authorization: Bearer` token is present, it is validated as
   a Google-issued identity token: issuer must be `https://accounts.google.com` or
   `accounts.google.com` (Google accepts either form), audience must be one of
   `platform.security.google.audiences` (see below), signature is verified against
   Google's published keys (`https://www.googleapis.com/oauth2/v3/certs`, fetched and
   cached by the library — no manual key rotation), expiry is checked, and
   `email_verified` must be `true` (anyone can create a Google account showing an
   address they do not own; Google then sends `email_verified: false`, and such a token
   is rejected with a 401). Routing
   between the two decoders is by the token's own (unverified) `iss` claim — a routing
   hint only, since the selected decoder still performs full signature/issuer/audience/
   expiry verification; a forged issuer can only route to a decoder that then rejects
   the token, never to one that wrongly accepts it. Only signed tokens are routed: an
   encrypted (JWE) or unsigned token is a 401 before any decoder sees it. See
   `CompositeJwtDecoder`.
3. Otherwise, unauthenticated — same as every other edge.

**Both paths resolve through the same `principalConverter` bean**
(`CloudflareAccessPrincipalConverter`, reused unchanged) **and therefore the same
`PrincipalDirectory.findHumanByEmail`.** `email` is the identity key this edge treats as
authoritative: Access asserts it directly, and a Google identity token's `email` claim is
used the same way — its `sub` (an opaque per-account subject id) is never consulted for
identity, exactly as the Cloudflare path never consults `sub` for a human caller. Keying
the two paths on different claims would silently split one person into two directory
entries with two sets of memberships; keying both on `email` is what makes them the same
principal by construction.

`platform.security.access.*` is optional here (unlike the `cloudflare` edge), but if
`team-domain` is set, `aud-tag` is then required too. `platform.security.google.audiences`
must always be non-empty. A missing required value refuses to boot, at bean-creation
time.

**Multiple Google audiences**: Google requires a separate native OAuth client for mobile,
distinct from the web client, so tokens legitimately arrive with different `aud` values.
`platform.security.google.audiences` is a list; any configured value is accepted.

This is a new capability, not a replacement — `cloudflare`, `oidc` and `local` are
unaffected; adopt `composite` by changing `platform.security.edge` yourself.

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
# application-local.yml - read only with the local profile on
platform:
  security:
    edge: local
```

Turn the `local` profile on where you run locally (for example
`tasks.bootRun { systemProperty("spring.profiles.active", "local") }`), never in
packaged configuration.

```kotlin
@Autowired lateinit var localTokenMinter: LocalTokenMinter

val token = localTokenMinter.mintForHuman("demo@example.com")
val serviceToken = localTokenMinter.mintForService("reporting-service")
```

```bash
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/greeting
```

`LocalTokenMinter` mints **real, signed JWTs** — RS256, with an RSA key the local edge
generates in memory when the application starts (key id `local-edge`). No key ships in
the library, so nothing outside the running application can mint a token it accepts,
and a restart invalidates tokens minted before it. Tokens use the same claim shape Cloudflare Access produces (`email` for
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

Both exist so a copy-pasted local config can never reach production silently. Keep
`edge: local` in `application-local.yml` (a profile-specific file), never in the
`application.yml` every environment reads, and leave `spring.profiles.active` out of
packaged configuration: turn the profile on where you run locally, for example
`tasks.bootRun { systemProperty("spring.profiles.active", "local") }` in
`build.gradle.kts`.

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
