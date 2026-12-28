# Configure the filter chains

Module: `platform-security` (`hu.gergoimre.platform.security.chain`).

Two filter chains secure every request: the API chain and Actuator's management chain.
Here you'll narrow the API chain for a front end, set CORS and the cross-site check, and
open Actuator endpoints deliberately.

## The API chain

One `SecurityFilterChain`, active in every environment, for every edge:

- **Stateless**: `SessionCreationPolicy.STATELESS`, no session, no cookie-based auth.
- **No CSRF token** — there is no session or form login to protect. Where the edge turns
  a browser cookie into the authentication header, a same-origin check rejects
  cross-site writes instead (see [Cross-site requests](#cross-site-requests)).
- **Security headers**: `Content-Security-Policy: default-src 'none'`, HSTS with
  `includeSubDomains`, `X-Frame-Options: DENY`.
- **CORS**: built from `platform.security.cors.*` ([CORS](#cors)).
- **Default-deny**: `anyRequest().authenticated()` — a new endpoint is closed until you
  explicitly relax it. Forgetting `@HasAuthority` costs a support ticket ("I get a
  401"), not a breach.
- **401/403** both render as `Problems`/`ProblemDetail`, wired to both the
  OAuth2-resource-server entry point (the token-present failure path: bad signature,
  expired, not provisioned) and the general `exceptionHandling` entry point (the
  no-token path) — so a denial looks identical no matter which layer produced it.

> [!NOTE]
> If no edge is selected, `apiChain`'s required `EdgeJwtCustomizer` constructor
> parameter has no bean to inject — the context fails to start. It never silently opens.

## API paths and an SPA chain

By default the API chain covers every request. A browser front end served from the same
process needs a different chain, because the API chain's
`Content-Security-Policy: default-src 'none'` would stop the page loading its own
scripts. Narrow the API chain and declare your own chain for the rest:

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

No `@Order` is needed. Spring Security tries chains in order and the first matching one
handles the request: the management chain (`HIGHEST_PRECEDENCE`), the API chain
(`HIGHEST_PRECEDENCE + 1`), then yours (with no `@Order`, it sorts last). Give your chain a `securityMatcher` only if you have more than one.

Guards keep the split safe:

- If `path-patterns` is narrowed and none of your `SecurityFilterChain` beans matches
  every request (one built without `securityMatcher(...)`), the application refuses to
  boot (`apiChainCoverageGuard`); the other paths would otherwise pass through no
  security filter at all.
- A narrow chain of your own (say `securityMatcher("/spa/**")`) does not count: add a
  catch-all chain after it.
- Left at the default, the API chain matches any request, so Spring Security refuses to
  boot if you declare a chain it would shadow (`UnreachableFilterChainException`).

`public-paths` are `permitAll` inside the API chain: they keep its headers, CORS and
same-origin check, and a caller with a valid token is still authenticated there. A
request with an **invalid** bearer token is still rejected with `401`, because the token
is checked before authorization. Every other path under `path-patterns` stays
default-deny.

## CORS

```yaml
platform:
  security:
    cors:
      allowed-origins: ["https://app.example.com"]
      allowed-methods: [GET, POST, PUT, PATCH, DELETE]  # default
      allowed-headers: ["*"]                             # default
      allow-credentials: false                            # default
```

`allowed-origins` defaults to an empty list: no cross-origin browser access until you
set it.

A cross-origin request from an origin that is not allowed (or with a method or header
that is not) gets a `403` problem with `code` `request.cors_rejected`
(`SecurityError.CORS_REJECTED`), written by `ProblemDetailCorsProcessor`. "Cross-origin"
is judged against the origin the application sees, so behind a proxy configure
`server.forward-headers-strategy` or the browser's own origin looks foreign too.

## Cross-site requests

Spring's CSRF token protects a session cookie; the API chain has none, so it is off.
What matters instead is whether another site's page can make the browser send an
**authenticated** request:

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

Turn it on for `oidc` if your deployment adds credentials outside your code (say, a
proxy exchanging a session cookie for a bearer token); turn it off only if nothing but
your own clients can reach the API with credentials.

> [!IMPORTANT]
> Behind a reverse proxy or tunnel (Cloudflare Tunnel, for example), list your public
> origin in `cors.allowed-origins`, as in `allowed-origins: ["https://app.example.com"]`.

That is the one place the library learns your application's own origins, and the CORS
check needs it there anyway unless the proxy's forwarded headers are trusted. With it
set, an older browser's write from any other origin is rejected, including one that
matches the internal `Host`.

If your pages are served from more than one origin, list every one of them. One entry
may hold several, comma-separated (`allowed-origins: ["${BROWSER_ORIGINS}"]`): CORS and
this check read the same parsed list, split at the commas, trimmed, with a trailing
slash dropped. A blank entry, such as an unset placeholder, counts as no origin.

With `cors.allowed-origins` empty, the request's own host and port are the reference:
the `Host` header, or the forwarded host and port when `server.forward-headers-strategy`
is set. Behind a proxy that rewrites `Host` and is not trusted for forwarded headers,
an older browser's legitimate write is then rejected, so set `cors.allowed-origins`.
Browsers have sent `Sec-Fetch-Site` since 2023 (Safari 16.4), so this step only
matters for older ones.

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

> [!WARNING]
> **Set `management.server.port`.** Spring Boot does not require it, and without it
> Actuator runs on the application's own port: every endpoint on the allow-list is then
> open to anyone who can reach the API.

`prometheus` is on the default list, and its metrics give request counts and timings per
URL, which show who is using what and when. If the application cannot have a separate,
network-restricted management port, set `permitted-endpoints: [health]`.

**An empty list denies everything, including `health`** — it does not fall back to
"match everything." `EndpointRequest.to(vararg)` with an empty array means "match every
mapped endpoint," the opposite of an empty allow-list, so platform-security uses its own
never-match matcher instead.
See [Troubleshooting](../troubleshooting.md) if `/actuator/health` unexpectedly 401s.

## Gotchas

- Widening `permitted-endpoints` is a real security decision, not a config convenience —
  every id you add there is reachable with **zero** authentication on the management
  port.

## Next steps

- [Configuration reference](../reference/configuration.md#platformsecurity-platform-security):
  every property above, with its type and default.
- [Protect endpoints with permissions](authorization.md): require a specific authority
  on an endpoint with `@HasAuthority`.
- [Deploy and operate](../operations.md#management-port): run the management port in
  production.
