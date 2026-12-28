# Troubleshooting

Real error messages, their exact cause, and the fix. Every message below is quoted
verbatim from source — if what you're seeing doesn't match exactly, check the module
version, since a message could have changed between releases.

## Boot failures

### `platform.security.edge must be set to one of: [cloudflare, oidc, local, composite]`

**Cause**: `platform.security.edge` is unset.

**Fix**: set it explicitly — there is no default. See [Authentication](guides/authentication.md#selecting-an-edge).

### `platform.security.edge="X" is not recognized - must be one of: [cloudflare, oidc, local, composite]`

**Cause**: a typo, or a value from a different library/older config.

**Fix**: use exactly `cloudflare`, `oidc`, `local`, or `composite`.

### `platform.security.edge=local is only permitted with the 'local' or 'test' profile active - refusing to boot with active profiles [...]`

**Cause**: `edge=local` selected without `local` or `test` in `spring.profiles.active`
(or `@ActiveProfiles` in a test).

**Fix**: activate one of those profiles, or switch to `cloudflare`/`oidc` for this
environment. This guard exists specifically so a copy-pasted local config can't reach
production silently — do not work around it by adding `local`/`test` to a real
deployment's active profiles.

### `platform.clock=... is no longer supported: remove it. The default Clock is the system clock in platform.clock.zone (default UTC); for any other Clock, declare your own Clock bean.`

**Cause**: the scalar `platform.clock` property, removed in 0.10.0, is still set.

**Fix**: delete it. To set the clock's zone use `platform.clock.zone`; for a different
clock, declare a `Clock` bean. See [Clock discipline](guides/clock.md#configuration).

### `platform-security secures servlet web applications only (Spring MVC), and this is a reactive (WebFlux) application. ...`

**Cause**: the application runs on WebFlux. platform-security's edge and filter chains
are servlet filters, so in a reactive application they would never run and the
application would be left on Spring Boot's default security.

**Fix**: build the application on Spring MVC (`spring-boot-starter-web`), or remove
platform-security.

### `platform.security.api.path-patterns=[...] leaves every other path outside the API chain, and no other SecurityFilterChain bean matches every request, ...`

**Cause**: `platform.security.api.path-patterns` narrows the API chain, and none of the
application's own `SecurityFilterChain` beans matches every request: there is none, or
each has its own `securityMatcher(...)`.

**Fix**: declare a chain without `securityMatcher(...)` for the remaining paths (see
[Configure the filter chains](guides/security-chains.md#api-paths-and-an-spa-chain)), or remove
`path-patterns` so the API chain covers every request.

### `platform.security.access.team-domain is required when platform.security.edge=cloudflare`

### `platform.security.access.aud-tag is required when platform.security.edge=cloudflare`

**Cause**: `edge=cloudflare` selected without both required properties.

**Fix**: set `platform.security.access.team-domain` and `platform.security.access.aud-tag`.
See [Cloudflare Access](guides/auth-cloudflare.md).

### `platform-web schema has N pending migration(s) (1, ...) - run with platform.web.schema.management=migrate as a migrate-as-job step before starting the application, or set platform.web.schema.management=none to skip this check`

### `platform-security schema has N pending migration(s) (1, ...) - run with platform.security.schema.management=migrate as a migrate-as-job step before starting the application, or set platform.security.schema.management=none to skip this check`

**Cause**: `platform.web.schema.management` (or `.security.`) defaulted to `validate`
against a database with no `idempotency_keys`/`roles` table yet, or a new version added
a migration you haven't run.

**Fix**: run the migrate-as-job step (see [Operations: migrate-as-job](operations.md#migrate-as-job)),
then redeploy with `validate` (or leave it at the default). Don't set `migrate` as the
running application's own steady-state config — it's meant to be a one-shot job.

### `Unknown authorities in role_permissions: [X]`

**Cause**: a role in your `role_permissions` table grants an authority string no
`PermissionSet` bean declares — usually a typo, or a rename that didn't update the
database.

**Fix**: fix the authority string in `role_permissions`, or add it to a `PermissionSet`
if it's a legitimate new permission. See [Authorization: PermissionRegistry](guides/authorization.md#permissionregistry).

### `Endpoints require undeclared authorities: [X]`

**Cause**: a controller's `@HasAuthority("X")` value doesn't match any declared
`Permission.authority` in any `PermissionSet` bean.

**Fix**: add `X` to your permission enum and `PermissionSet`, or fix the typo in
`@HasAuthority`.

### `Cannot combine USD and EUR`

**Cause**: adding/subtracting/comparing two `Money` values with different currencies.

**Fix**: convert to a common currency before combining — `Money` deliberately never does
this for you. See [Money](guides/money.md).

## Request-time errors

### `401 Unauthorized`, `code: auth.unauthorized`

**Causes** (all render identically):
- No `Authorization` header (or, for Cloudflare, no `Cf-Access-Jwt-Assertion` header).
- Invalid signature, issuer, or audience.
- Valid, verified token, but `PrincipalDirectory` returned `null` — "authenticated at
  the edge, not provisioned in this application."
- On the `composite` edge's Google path specifically: the ID token verifies fully
  (signature, issuer, audience, expiry) but carries no `email` claim, because the OAuth
  client didn't request the `email`/`profile` scope. This lands in the same bucket as
  the "not provisioned" case above — `CloudflareAccessPrincipalConverter` is reused
  unchanged for both paths, so it isn't forked to name this cause distinctly.

**Fix**: for the third case specifically, check your `PrincipalDirectory` implementation
— the caller's email/client id doesn't match a provisioned principal. For the Google-path
case, check the OAuth client's configured scopes. Note the body doesn't distinguish which
of these happened (`NotProvisionedException`'s own `code` field is not currently
surfaced) — check server-side logs or your directory directly.

### `403 Forbidden`, `code: auth.forbidden`

**Cause**: a valid, provisioned caller, missing the specific authority a `@HasAuthority`
annotation requires.

**Fix**: check the caller's `AppPrincipal.authorities` (from your `PrincipalDirectory`)
against the endpoint's `@HasAuthority` value.

### `/actuator/health` (or another default endpoint) returns `401`

**Cause**: `platform.security.management.permitted-endpoints` was set to an **empty
list** — this denies everything, including the normally-open defaults, rather than
falling back to "allow everything." (This is deliberate: `EndpointRequest.to()` called
with an empty array actually means "match every endpoint," which is the opposite of
what an empty allow-list should mean — platform-security explicitly guards against
that.)

**Fix**: don't set the property to an empty list unless you genuinely want the
management port fully closed. Otherwise list the endpoint ids you want open.

### `400 Bad Request`, `code: request.idempotency_key_required`

**Cause**: an `@RequiresIdempotencyKey` endpoint called with no `Idempotency-Key`
header.

**Fix**: send the header. See [Idempotency](guides/idempotency.md).

### `400 Bad Request`, `code: request.idempotency_key_too_long`

**Cause**: the `Idempotency-Key` header is longer than 255 characters.

**Fix**: use a short random key, such as a UUID.

### `413 Content Too Large`, `code: request.idempotency_payload_too_large`

**Cause**: a request with an `Idempotency-Key` carried a body larger than
`platform.web.idempotency.max-body-size` (default `1MB`).

**Fix**: send a smaller body, or raise the limit for your application.

### A retried request with an `Idempotency-Key` ran twice

**Cause**: the caller was not signed in. Without an `AppPrincipal` there is no one to
scope the key to, so the filter neither stores nor replays the request.

**Fix**: keep idempotent endpoints behind authentication, or deduplicate unauthenticated
requests in your own code.

### `409 Conflict`, `code: request.idempotency_in_progress`

**Cause**: a concurrent request with the same `(Idempotency-Key, caller, endpoint)`
scope is still processing.

**Fix**: the client should back off and retry — not treat this as a permanent failure.

### `422 Unprocessable Entity`, `code: request.idempotency_payload_mismatch`

**Cause**: the same `Idempotency-Key` was reused with a **different** request: another
method, path or query string, or another body (byte comparison, not semantic JSON
equality — differently-ordered-but-equivalent JSON still triggers this).

**Fix**: the client must generate a fresh `Idempotency-Key` for a genuinely different
request; reusing a key implies "this is the same request as before."

### `409 Conflict`, `code: web.etag.version_mismatch`

**Cause**: `ETagSupport.requireIfMatch` was called with an `If-Match` header that
doesn't match the resource's current version.

**Fix**: the client should re-fetch the resource, get its current `ETag`, and retry the
write with that. See [ETag](guides/etag.md).

### `428 Precondition Required`, `code: web.etag.if_match_required`

**Cause**: `ETagSupport.requireIfMatch(..., required = true)` was called on a request
with no `If-Match` header.

**Fix**: read the resource first and send its `ETag` back as `If-Match`; the problem's
`expectedETag` is the current one. See [ETag](guides/etag.md).

### `400 Bad Request`, `code: paging.invalid_cursor`

**Cause**: a client-supplied cursor is malformed, tampered, or signed with a key your
`CursorCodec` no longer knows (fully rotated out of `previousKeys`).

**Fix**: the client should discard the cursor and restart pagination from the beginning.
See [Pagination](guides/pagination.md).

### `400 Bad Request`, `code: money.unknown_currency`

**Cause**: `CurrencyCode.of` (directly, or via `Money.of(amount, currencyCode: String)`)
was called with a code that isn't a currency this enum recognises — often a typo, a
lowercase code, or a code Frankfurter does not serve rates for. The invalid input
itself is carried in the response as the `invalidCurrency` property, never in `code`
(fixed in 0.6.1 — before that, `properties = mapOf("code" to code)` clobbered the
stable `money.unknown_currency` value with the raw invalid string; see
[CHANGELOG.md](../CHANGELOG.md)).

**Fix**: validate the code against `CurrencyCode.ofOrNull` client-side. See
[Money](guides/money.md).

### `500 Internal Server Error`, `code: money.no_minor_unit`

**Cause**: `Money.scaledToCurrency` was called on an amount in a currency with no
defined minor unit (`CurrencyCode.defaultFractionDigits == null` — `XDR`, the precious
metals, or a non-ISO code such as `CNH`); there is no correct scale to round to, so this is a
programming error at the call site, not bad client input.

**Fix**: guard the call with `currency.hasMinorUnit`, or use
`Money.scaledToCurrencyOrSelf`, which passes such amounts through unchanged. See
[Money](guides/money.md).

### `500 Internal Server Error`, `code: internal`

**Cause**: an unhandled exception. The body deliberately carries no further detail.

**Fix**: check server-side logs for `"Unhandled exception"` at `ERROR` — the full
exception and stack are there, never in the response.

## Test-authoring failures

### `FrameworkExceptionHandler` seems to "never match" in a standalone MockMvc test

**Cause**: the test's `JsonMapper` is missing the Kotlin module (or an equivalent
Kotlin-strict setup) — `ExceptionHandlerExceptionResolver` matches the handler, fails to
*serialize* the response body, catches that failure internally, and rethrows the
**original** exception. The failure looks identical to "the advice never matched," but
it's a serialization gap. (Jackson 3's databind has `java.time` support built in, so a
missing `Instant timestamp` serializer is no longer the trap it was under Jackson 2 —
only the Kotlin module still needs registering explicitly.)

**Fix**: build the test `JsonMapper` explicitly with
`JsonMapper.builder().addModule(KotlinModule.Builder().build())...build()` — never a
bare `JsonMapper()`. See [Testing](testing.md#testing-exception-rendering).

### A missing required Kotlin field in a test DTO doesn't produce a `400`

**Cause**: the missing field is a **primitive** type (`Int`, `Long`, `Boolean`, ...) —
jackson-module-kotlin's missing-constructor-parameter detection doesn't fire for
primitives; a missing one just deserializes to `0` with no exception, even with
`KotlinFeature.StrictNullChecks` enabled.

**Fix**: use a reference type (`String`, a boxed wrapper, another object) when testing
this specific translation path.

### `IllegalStateException: No setter found for property` overriding a nested `@ConfigurationProperties` bean

**Cause**: re-binding a nested aggregate (e.g. `PlatformSecurityProperties.Cors`) onto an
already-constructed `@Bean @Primary` override, when any environment key exists under
that nested prefix.

**Fix**: set nested values directly in the constructor call in your override, not via
`@TestPropertySource`. A top-level scalar (e.g. `edge`) is tolerated either way.

### `Found non-empty schema... but no schema history table` from your application's own Flyway

**Cause**: your application's own `FlywayAutoConfiguration` ran against a database whose
`idempotency_keys`/`roles` tables were created by the **library's** separate embedded
Flyway instance — from your app's Flyway's own point of view, that's "non-empty, no
history table."

**Fix**: set `spring.flyway.baseline-on-migrate=true` on your own Flyway config, with
`spring.flyway.baseline-version=0` if your migrations start at `V1`. See
[Schema migrations](guides/schema-migrations.md#your-own-flyway-against-the-same-database).

### Your application's `V1` migration never ran, with no error

**Cause**: `spring.flyway.baseline-on-migrate=true` with the default `baseline-version`
of `1`. On a fresh database the library's tables already exist, so your Flyway baselines
at version `1` and treats `V1__...` as applied. `flyway_schema_history` shows a single
`BASELINE` row where `V1` should be.

**Fix**: set `spring.flyway.baseline-version=0`. On a database that already baselined
wrongly, apply the skipped migration's changes yourself (or recreate the database) and
then delete the `BASELINE` row so Flyway records `V1` properly; check with
`flyway info` first. See
[Schema migrations](guides/schema-migrations.md#your-own-flyway-against-the-same-database).

## Still stuck?

Check [FAQ](faq.md) for "why doesn't this library do X" questions, or the exact
guide page for the feature involved — each one has its own "Behaviour under failure"
section with the complete list of failure modes for that feature.

## Next steps

- [FAQ](faq.md): "why doesn't this library do X" questions.
- [Error responses](reference/error-responses.md): every status and `code` the framework
  produces.
- [Configuration reference](reference/configuration.md): every property, its type and
  default.
