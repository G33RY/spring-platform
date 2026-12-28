# Authorization

Module: `platform-security` (`hu.gergoimre.platform.security.authz`,
`hu.gergoimre.platform.security.chain`).

Once a request has an `AppPrincipal` (see [Authentication](authentication.md)), two
questions remain: does *this endpoint* require a specific authority, and does the
*caller* hold it? spring-platform answers both at compile-ish time (a typo'd authority
string fails your build's boot smoke test, not a customer's request) and at request time
(a `@PreAuthorize` check Spring Security already knows how to enforce).

## `@HasAuthority`

### Why

A raw `@PreAuthorize("hasAuthority('...')")` string is unchecked — nothing catches a
typo, a stale authority after a rename, or an endpoint that requires a permission your
app never declared. `@HasAuthority` is a templated meta-annotation over the same
mechanism, PLUS a boot-time catalogue check.

### How

```kotlin
@RestController
@RequestMapping("/api/v1")
class GreetingController {
    @GetMapping("/greeting")
    @HasAuthority("app:greeting:read")
    fun greeting(principal: AppPrincipal): GreetingResponse = GreetingResponse("Hello, ${principal.subject}")
}
```

`@HasAuthority("app:greeting:read")` **is** `@PreAuthorize("hasAuthority('app:greeting:read')")`
— no custom `AuthorizationManager`, no per-call SpEL. It can target a method or an
entire class (every endpoint in the class then requires that authority). An endpoint
with no `@HasAuthority` still requires authentication (default-deny — see below), just
no specific authority.

### Declaring your permission catalogue

```kotlin
enum class AppPermission(override val authority: String) : Permission {
    GREETING_READ("app:greeting:read"),
}

@Configuration
class AppPermissionsConfiguration {
    @Bean
    fun appPermissions(): PermissionSet = PermissionSet(AppPermission.entries)
}
```

`Permission` (one property, `authority: String`) lives in `platform-core` — no instances
ship with the library. Each module or app declares its own catalogue as a typed enum
implementing it, and exposes it as a `PermissionSet` bean. Every `PermissionSet` bean in
the context is collected at boot.

## `PermissionRegistry`

### What it validates

`PermissionRegistry` is an `ApplicationRunner` — it runs before the application is
marked ready, so a failing check never serves a single request. It validates **two**
directions:

1. **Every authority in `role_permissions` is declared.** If a role grants an authority
   no `PermissionSet` bean declares:
   ```
   Unknown authorities in role_permissions: [test:unknown]
   ```
2. **Every `@HasAuthority` on a mapped endpoint is declared** (checked on the method,
   and — for a class-level annotation — on the declaring bean's type):
   ```
   Endpoints require undeclared authorities: [test:unmapped]
   ```

It does **not** check the reverse: a declared permission no role currently grants is
fine — roles are composed in an admin screen after deploy, so an unused-so-far
permission is a normal, expected state right after adding a feature.

### Configuration

No property — `PermissionRegistry` is unconditional whenever `platform-security` is on
the classpath (override the bean with `@ConditionalOnMissingBean` if you need to
customize it).

### Behaviour under failure

Both checks throw `IllegalStateException` from `run()` — the Spring context fails to
start, with the exact message above. There is no partial-start / degraded mode.

## The roles schema — how an app composes roles

```sql
CREATE TABLE roles (name text PRIMARY KEY, description text NOT NULL, system boolean NOT NULL DEFAULT false);
CREATE TABLE role_permissions (role_name text NOT NULL REFERENCES roles (name) ON DELETE CASCADE, authority text NOT NULL, PRIMARY KEY (role_name, authority));
CREATE TABLE user_roles (subject text NOT NULL, role_name text NOT NULL REFERENCES roles (name), PRIMARY KEY (subject, role_name));
```

Full column reference: [`docs/reference/schema.md`](../reference/schema.md#roles--role_permissions--user_roles-platform-security).

**Important**: this schema is read **only at boot**, by `PermissionRegistry`'s
consistency check — nothing in `platform-security` joins `user_roles`/`role_permissions`
at request time to compute a caller's live authorities. If you want these tables to be
the actual source of `AppPrincipal.authorities`, your own
[`PrincipalDirectory`](authentication.md#principaldirectory--you-implement-this)
implementation must query them itself (directly, or through your own cached read model)
— the library only uses them to catch a typo or a stale reference before it reaches
production.

## The API chain

One `SecurityFilterChain`, active in every environment, for every edge:

- **Stateless**: `SessionCreationPolicy.STATELESS` — no session, no cookie-based auth.
- **No CSRF token** — there is no session or form login to protect. Where the edge turns
  a browser cookie into the authentication header, a same-origin check rejects
  cross-site writes instead (see [Cross-site requests](#cross-site-requests)).
- **Security headers**: `Content-Security-Policy: default-src 'none'`, HSTS with
  `includeSubDomains`, `X-Frame-Options: DENY`.
- **CORS**: built from `platform.security.cors.*` (see below).
- **Default-deny**: `anyRequest().authenticated()` — a new endpoint is closed until you
  explicitly relax it. The failure mode of forgetting to add `@HasAuthority` is a
  support ticket ("I get a 401"), not a breach.
- **401/403** both render as `Problems`/`ProblemDetail`, wired to both the
  OAuth2-resource-server entry point (the token-present failure path: bad signature,
  expired, not provisioned) and the general `exceptionHandling` entry point (the
  no-token path) — so a denial looks identical no matter which layer produced it.

If no edge is selected, `apiChain`'s required `EdgeJwtCustomizer` constructor parameter
has no bean to inject — the context fails to start. It never silently opens.

### API paths and an SPA chain

By default the API chain covers every request. An application that also serves a
browser front end from the same process needs a different chain for it: the API
chain's `Content-Security-Policy: default-src 'none'` would stop the page from loading
its own scripts. Narrow the API chain and declare your own chain for the rest:

```yaml
platform:
  security:
    api:
      path-patterns: ["/api/**"]
      public-paths: ["/api/health"]   # no authentication, same headers
```

```kotlin
@Configuration
class SpaSecurityConfiguration {
    @Bean
    fun spaChain(http: HttpSecurity): SecurityFilterChain =
        http
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .headers { it.contentSecurityPolicy { csp -> csp.policyDirectives("default-src 'self'") } }
            .build()
}
```

No `@Order` is needed. Spring Security tries chains in order and the first whose
matcher fits handles the request: the management chain (`HIGHEST_PRECEDENCE`), then the
API chain (`HIGHEST_PRECEDENCE + 1`), then yours (a `SecurityFilterChain` bean with no
`@Order` sorts last). Give your chain a `securityMatcher` only if you have more than one.

Two guards keep the split safe:

- If `path-patterns` is narrowed and none of your `SecurityFilterChain` beans matches
  every request (one built without `securityMatcher(...)`), the application refuses to
  boot (`apiChainCoverageGuard`); the other paths would otherwise pass through no
  security filter at all. A narrow chain of your own (say `securityMatcher("/spa/**")`)
  does not count: add a catch-all chain after it.
- Left at the default, the API chain matches any request, so Spring Security refuses to
  boot if you declare a chain it would shadow (`UnreachableFilterChainException`).

`public-paths` are `permitAll` inside the API chain: they keep its headers, CORS and
same-origin check, and a caller with a valid token is still authenticated there. A
request with an **invalid** bearer token is still rejected with `401`, because the token
is checked before authorization. Every other path under `path-patterns` stays
default-deny.

### CORS

```yaml
platform:
  security:
    cors:
      allowed-origins: ["https://app.example.com"]
      allowed-methods: [GET, POST, PUT, PATCH, DELETE]  # default
      allowed-headers: ["*"]                             # default
      allow-credentials: false                            # default
```

`allowed-origins` defaults to an empty list — meaning no cross-origin browser access is
configured until you set it.

A cross-origin request from an origin that is not allowed (or with a method or header
that is not) gets a `403` problem with `code` `request.cors_rejected`
(`SecurityError.CORS_REJECTED`), written by `ProblemDetailCorsProcessor`. "Cross-origin"
is judged against the origin the application sees, so behind a proxy configure
`server.forward-headers-strategy` or the browser's own origin looks foreign too.

### Cross-site requests

Spring's CSRF token protects a session cookie; the API chain has none, so it is off.
The question that matters instead is whether a page on another site can make the
browser send an **authenticated** request:

- **`oidc` and `local`**: no. The bearer token is a header only your own front-end code
  adds; a foreign page cannot make the browser attach it.
- **`cloudflare` and `composite`**: yes. Cloudflare Access sets a `CF_Authorization`
  cookie for the browser and, at the edge, turns it into the `Cf-Access-Jwt-Assertion`
  header on every request that carries it — a cross-site form post included (the
  cookie's `SameSite` setting is the only other guard, and it is configured in Access,
  not here).

So on `cloudflare` and `composite` the API chain runs `SameOriginFilter`, right after
CORS. For an unsafe method (anything but `GET`, `HEAD`, `OPTIONS`, `TRACE`):

1. an `Origin` listed in `platform.security.cors.allowed-origins` passes. `*` is not an
   origin here: it lets any site read responses through CORS, but never makes a write
   trusted, and counts as no origin listed in step 4;
2. `Sec-Fetch-Site: same-origin` or `none` passes; `same-site` and `cross-site` are
   rejected (a sibling subdomain is another origin);
3. a request with neither header is not from a browser and passes;
4. without `Sec-Fetch-Site` (an older browser), any other `Origin` (including `null`) is
   rejected when `cors.allowed-origins` is set: those are your application's own origins,
   and the `Host` it receives may be an internal one. Only when `cors.allowed-origins` is
   empty does an `Origin` pass whose host and port match the request's own, as the
   servlet container reports them.

A rejection is a `403` problem with `code` `request.cross_site_rejected`
(`SecurityError.CROSS_SITE_REJECTED`). Safe methods are never checked, so they must not
change state.

```yaml
platform:
  security:
    csrf:
      same-origin: true   # unset: on for cloudflare/composite, off for oidc/local
```

Turn it on for `oidc` if your deployment adds credentials outside your code (a proxy
that exchanges a session cookie for a bearer token, for example); turn it off only if
nothing but your own clients can reach the API with credentials.

Behind a reverse proxy or tunnel (Cloudflare Tunnel, for example), list your public
origin in `cors.allowed-origins`, as in `allowed-origins: ["https://app.example.com"]`.
That is the one place the library learns your application's own origins, and the CORS
check needs it there anyway unless the proxy's forwarded headers are trusted. With it
set, an older browser's write from any other origin is rejected, including one that
matches the internal `Host`. If your pages are served from more than one origin, list
every one of them. One entry may hold several, comma-separated
(`allowed-origins: ["${BROWSER_ORIGINS}"]`): CORS and this check read the same parsed
list, split at the commas, trimmed, with a trailing slash dropped. A blank entry, such as
an unset placeholder, counts as no origin.

With `cors.allowed-origins` empty, the request's own host and port are the reference:
the `Host` header, or the forwarded host and port when `server.forward-headers-strategy`
is set. Behind a proxy that rewrites `Host` and is not trusted for forwarded headers,
an older browser's legitimate write is then rejected, so set `cors.allowed-origins`.
Browsers have sent `Sec-Fetch-Site` on every request since 2023 (Safari 16.4), so this
step only matters for older ones.

## Management port

The management chain (Actuator, on `management.server.port`) is evaluated **first**,
matched by `EndpointRequest.toAnyEndpoint()` rather than by port — Spring Boot does not
isolate filter chains per port, so both chains see every request regardless of which
port it arrived on.

```yaml
platform:
  security:
    management:
      permitted-endpoints: [health, info, prometheus, metrics]  # default: [health, info, prometheus]
```

Everything on the allow-list is open with **no authentication**; everything else on this
chain is a hard `denyAll()`. Widen the list deliberately, for a deployment where the
management port is genuinely network-restricted (reachable only inside the
cluster/VPC) — never expose it publicly.

**Set `management.server.port`.** Spring Boot does not require it, and without it
Actuator runs on the application's own port: every endpoint on the allow-list is then
open to anyone who can reach the API. `prometheus` is on the default list, and its
metrics give request counts and timings per URL, which show who is using what and when.
If the application cannot have a separate, network-restricted management port, set
`permitted-endpoints: [health]`.

**An empty list denies everything, including `health`** — it does not fall back to
"match everything." (`EndpointRequest.to(vararg)` called with an empty array actually
means "match every mapped endpoint," which is the opposite of what an empty allow-list
should mean — platform-security special-cases this with its own never-match matcher.
See [Troubleshooting](../troubleshooting.md) if `/actuator/health` unexpectedly 401s.)

## `PlatformSecurityArchRules`

Shipped in `platform-security`'s `testFixtures` — two structural rules you can run
against your **own** application's compiled classes, the same way the library runs them
against itself. The real file from
[`examples/single-tenant`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/ArchitectureTest.kt)
— substitute your own package for `hu.gergoimre.platform.examples.singletenant`:

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/ArchitectureTest.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import hu.gergoimre.platform.security.test.PlatformSecurityArchRules
import org.junit.jupiter.api.Test

/** The pattern a consuming project follows: run the published rules over its own classes. */
class ArchitectureTest {
    private val classes =
        ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .importPackages("hu.gergoimre.platform.examples.singletenant")

    @Test
    fun `no JWT type leaks outside an edge package`() {
        PlatformSecurityArchRules.jwtStaysAtTheEdge.check(classes)
    }

    @Test
    fun `no raw PreAuthorize outside an authz package`() {
        PlatformSecurityArchRules.noRawPreAuthorize.check(classes)
    }
}
```

| Rule | Enforces | Because |
| --- | --- | --- |
| `jwtStaysAtTheEdge` | No class outside a package with an `edge` segment (`..edge..`) depends on any `org.springframework.security.oauth2..` type. | Only the edge adapter should know how callers authenticate. |
| `noRawPreAuthorize` | No class outside a package with an `authz` segment (`..authz..`) depends on `@PreAuthorize`/`@PostAuthorize`. | A raw `@PreAuthorize` bypasses `PermissionRegistry`'s catalogue check — always use `@HasAuthority`. |

Add the dependency and match the same package-naming convention (put your edge
implementations under a package segment literally named `edge`, your authorization code
under `authz`) for these rules to mean anything against your own code:

```kotlin
testImplementation(testFixtures("hu.gergoimre.platform:platform-security:<version>"))
```

## Testing it

`examples/single-tenant`'s `reporting-service` principal holds `app:greeting:read` but
not `app:orders:charge` (see [`InMemoryPrincipalDirectory`](authentication.md#principaldirectory--you-implement-this))
— [`OrdersControllerTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt)
uses exactly that to prove a valid-but-under-permissioned caller gets `403`:

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt#L95-L108 -->
```kotlin
    @Test
    fun `a caller without the charge authority is forbidden`() {
        val token = localTokenMinter.mintForService("reporting-service")

        val response = charge("4", token, """{"amount":1000}""", UUID.randomUUID().toString())

        assertThat(response.status).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(response.responseBody).contains("auth.forbidden")
        // @HasAuthority is method security: the denial is an AccessDeniedException thrown
        // inside the controller call, rendered by FrameworkExceptionHandler.onDenied() -
        // not by this app's CustomAccessDeniedConfiguration override, which only applies
        // to a denial at the filter-chain level. See CustomAccessDeniedConfigurationTest
        // and docs/guides/overriding-beans.md.
    }
```

See [`PlatformSecurityIntegrationTest`](../../platform-security/src/test/kotlin/hu/gergoimre/platform/security/PlatformSecurityIntegrationTest.kt)
for the library's own full-chain test, and [Testing](../testing.md) for the general
pattern.

## Gotchas

- `@HasAuthority`'s value is a plain string, not a typed `Permission` reference — a
  Kotlin/Java annotation attribute can't be an interface type. Safety comes entirely
  from `PermissionRegistry`'s boot-time check, not from the compiler.
- If you inject `RequestMappingHandlerMapping` yourself (as `PermissionRegistry` does),
  qualify it: `@Qualifier("requestMappingHandlerMapping")`. Actuator's
  `@ControllerEndpoint` support registers a second bean of the same type
  (`controllerEndpointHandlerMapping`), which otherwise makes the injection ambiguous.
- Widening `permitted-endpoints` is a real security decision, not a config convenience —
  every id you add there is reachable with **zero** authentication on the management
  port.
