# Extend and tune

Most applications need none of this page. Read it when you plug your own store, edge or
error catalogue into the libraries, run many replicas, or tune performance.

On this page you'll find every extension point, add a custom authentication edge, use
`platform-core` without Spring Boot, and see how each feature behaves across replicas.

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

> [!IMPORTANT]
> `EdgeConfigurationGuard`'s `KNOWN_EDGES` set is fixed to the library's four values, so
> a custom edge **cannot** be selected via `platform.security.edge`. Gate your new
> edge's `@Configuration` on a different property of your own instead, and leave
> `platform.security.edge` set to one of the four known values.

A custom value fails that guard's "unrecognized edge" check, and the check cannot be
relaxed by overriding the bean: `EdgeConfigurationGuard` is a final class whose only
constructor runs the `KNOWN_EDGES` check in `init`, and the `@ConditionalOnMissingBean`
is type-scoped, so any replacement bean must be that same class and throws the same way.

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
type anywhere in `src/main`. A multi-tenant project adds a `TenantId`, a
`PrincipalDirectory` that sets a `tenant` attribute, and tenant-scoped data access, all
in its own code: see [Build a multi-tenant app](tenancy.md).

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

## Next steps

- [Replace an auto-configured bean](guides/overriding-beans.md): every override point,
  in one table.
- [API reference](reference/api.md#module-dependency-matrix): the module dependency
  matrix and every public type's contract.
- [Build a multi-tenant app](tenancy.md): the full tenancy pattern.
