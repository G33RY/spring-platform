# Advanced

Extension points, multi-instance behavior, tenancy, performance tuning, and embedding
without Spring Boot. The worked-example walkthrough is now
[Tour the two example apps](tutorial/example-apps.md).

## Custom policies and extension points

| Seam | What you plug in | Where |
| --- | --- | --- |
| `IdempotencyStore` | A non-JDBC backing store (Redis, DynamoDB, ...) | [Idempotency](guides/idempotency.md#custom-idempotencystore-implementations) |
| `RequestContextContributor` | Extra MDC keys (tenant, region, feature cohort) | [Observability](guides/observability.md#the-request-context-mdc-filter) |
| `PrincipalDirectory` | Your own user/service-account store | [Authentication](guides/authentication.md#principaldirectory--you-implement-this) |
| `ClaimsPrincipalConverter` subclass | A new authentication edge, or non-standard claim mapping | See below |
| `ErrorType` / `PlatformException` subclass | Your own domain error catalogue | [Errors and Problems](guides/errors-and-problems.md) |
| Any `@ConditionalOnMissingBean` bean | Anything | [Overriding beans](guides/overriding-beans.md) — the full table |

### Adding a new authentication edge

The library ships four (`cloudflare`, `oidc`, `local`, `composite`), but the seam is a
plain `Converter<Jwt, AbstractAuthenticationToken>` — nothing stops you from adding your
own `@Configuration` that provides a `JwtDecoder`, optionally a `BearerTokenResolver`,
and a `ClaimsPrincipalConverter` subclass, the same shape `CloudflareAccessConfiguration`
and `OidcEdgeConfiguration` already use (see
[`docs/reference/api.md`](reference/api.md#platform-security) for both contracts). Build
one following the shipped edges as your template, and note the constraint below before
you do.

`EdgeConfigurationGuard`'s `KNOWN_EDGES` set is fixed to the library's four values, so a
custom edge **cannot** be selected via `platform.security.edge` — a custom value fails
that guard's "unrecognized edge" check, and the check cannot be relaxed by overriding the
bean: `EdgeConfigurationGuard` is a final class whose only constructor runs the
`KNOWN_EDGES` check in `init`, and the `@ConditionalOnMissingBean` is type-scoped, so any
replacement bean must be that same class and throws the same way. Gate your new edge's
`@Configuration` on a different property of your own instead, and leave
`platform.security.edge` set to one of the four known values.

### Embedding without Spring Boot

`platform-core` has **no Spring dependency at all** — every type in it (`ErrorType`,
`PlatformException`, `AppPrincipal`, `Money`, `Cursor`/`CursorCodec`, `DomainEvent`,
`deterministicId`, `Identifier`) works identically in a plain JVM application, a CLI, or
a non-Spring service. Depend on `platform-core` alone:

```kotlin
dependencies {
    implementation("hu.gergoimre.platform:platform-core:1.0.0")
}
```

The other three modules are Spring-Boot-auto-configuration-shaped and assume a Spring
context — they are not designed to be embedded piecemeal outside one.

## Multi-instance behavior

- **Idempotency**: safe across replicas by construction — the dedupe primitive is a
  database-level unique constraint (`uq_idempotency_scope`), not in-process state. Two
  replicas racing to `begin` the same scope: one gets `Began`, the other reads back
  `InProgress`/`Completed`.
- **Schema migration**: `migrate` mode is safe to run from multiple instances
  concurrently (Flyway's own locking handles that), but running it as a **separate**
  migrate-as-job step — not as part of every replica's boot — avoids every replica
  racing to acquire that lock at once during a rolling deploy. See
  [Operations: migrate-as-job](operations.md#migrate-as-job).
- **`PermissionRegistry`**: runs independently on every instance at boot (it's an
  `ApplicationRunner`, not a distributed lock) — a validation failure on one instance
  fails that instance's boot; it does not coordinate with sibling instances.
- **`MutableClock`**: test-only, single-JVM — irrelevant to production multi-instance
  behavior.

## Tenancy

spring-platform is deliberately **tenant-agnostic**: no module has a `tenantId` field or
type anywhere in `src/main`. The full pattern — worked from
[`examples/multi-tenant`](../examples/multi-tenant) — lives in
[`docs/tenancy.md`](tenancy.md). In short, a multi-tenant project adds exactly three
things, all in its own code:

1. A `TenantId` value class and an `AppPrincipal.tenantId` extension property built on
   `requireAttribute("tenant")`.
2. A `PrincipalDirectory` implementation that populates the `tenant` attribute per
   principal.
3. Data access scoped by `principal.tenantId` at the boundary — generalized in a real
   Postgres-backed project into a row-level-security policy, using a per-statement
   connection hook (e.g. a jOOQ `ExecuteListener`) to set a **transaction-local**
   `app.tenant_id` (`set_config(..., true)`, never session scope — see
   [`docs/tenancy.md`](tenancy.md#3-data-access-scoped-by-tenantid) for why session
   scope leaks a tenant across pooled-connection requests, and why every tenant-scoped
   access must therefore run inside an explicit transaction).

Read [`docs/tenancy.md`](tenancy.md) for the full write-up, including the optional
ArchUnit rule pattern for enforcing tenant-scoped parameters structurally.

## Performance tuning

- **HTTP SLO buckets** (`httpServerRequestsSloCustomizer`) are fixed at 100ms/500ms/2s
  and not configurable via a property — override the `httpServerRequestsSloCustomizer`
  bean if your SLOs use different boundaries.
- **Idempotency-Key filter** reads the full request body into memory to compute a
  SHA-256 hash (`request.inputStream.readBytes()`) — for very large request bodies on
  idempotent-write endpoints, this is a real memory cost per in-flight request; keep
  idempotent endpoints to reasonably small payloads, or don't mark large-upload
  endpoints `@RequiresIdempotencyKey`.
- **`PrincipalDirectory` is called once per authenticated request**, with no caching by
  the library — if your lookup hits a database or a remote service, cache inside your
  own implementation (mind the staleness window a cache introduces for role changes).
- **Common metric tags** (`environment`) apply to every meter — this is standard
  Micrometer overhead, not something this library adds on top.
- The Gradle build itself is tuned for a memory-constrained CI host (see
  [`AGENTS.md`](../AGENTS.md)) — this doesn't affect a consuming application's runtime
  performance, only how the library itself is built.

## Module dependency matrix

| Module | platform-core | platform-web | platform-security | platform-observability | Applies Spring Boot plugin | Publishes |
| --- | :---: | :---: | :---: | :---: | :---: | :---: |
| platform-core | — | — | — | — | no | yes |
| platform-web | api (main) | — | — | test source set (consumes observability's testFixtures) | no | yes |
| platform-security | api (main) | implementation (main) | — | test source set (consumes observability's testFixtures) | no | yes |
| platform-observability | api (main) | — | — | — | no | yes |
| examples/single-tenant | implementation | implementation | implementation | implementation | **yes** | no (`Not published`) |
| examples/multi-tenant | implementation | implementation | implementation | implementation | **yes** | no (`Not published`) |

Notes:

- Only the two examples apply the actual Spring Boot Gradle plugin (`bootRun`/`bootJar`)
  — the four library modules use only `platform.spring-conventions` (a Spring Boot BOM
  import for dependency versions), never the plugin itself.
- `platform-security` depends on `platform-web` internally (for `Problems`, to render
  its own 401/403) but does **not** re-export it as `api` — a consumer that wants
  platform-web's public API directly (e.g. `Problems`, `ETagSupport`) must add
  `platform-web` explicitly, which both examples do.
- `platform-observability` is a `test`+`testFixtures`-only dependency of both
  `platform-web` and `platform-security` (for `MutableClock` in their own test suites) —
  it is not on their **main** compile classpath; a real application still adds it
  explicitly for the `Clock` bean and MDC filter.

See [`docs/reference/api.md`](reference/api.md) for the full type-level contract of
every public type these modules expose.
