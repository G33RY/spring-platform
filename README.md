# spring-platform

Four small Kotlin / Spring Boot library artifacts that every backend project in this
organisation consumes: a tenant-agnostic core, a web layer, a security edge, and
observability wiring. Each is independently versioned and published to GitHub
Packages.

## The one design rule: tenant-agnostic

Nothing in these libraries requires a tenant. A single-tenant app uses every type
as-is; a multi-tenant app carries its tenant through the same types without forking
them. `AppPrincipal` has no `tenantId` field — a multi-tenant project adds one as an
extension property over its `attributes` map. See [`docs/tenancy.md`](docs/tenancy.md)
for the full pattern and worked example.

## Modules

- **`platform-core`** — no Spring dependency at all. `ErrorType`/`PlatformException`
  (the shared error contract), `Permission`/`PrincipalKind`/`AppPrincipal` (the shared
  authorization contract), `Money`, a keyset `Cursor` (HMAC-signed, with a key-rotation
  seam), `DomainEvent`, `deterministicId`, and the `Identifier` JDBC helper for id value
  classes.
- **`platform-web`** — `Problems` (RFC 9457 `ProblemDetail`), the three-tier
  `FrameworkExceptionHandler`, Jackson defaults (non-null, ISO dates, tolerant reader),
  the `AppPrincipal` argument resolver, the `Idempotency-Key` filter (with a JDBC
  `IdempotencyStore` and its DDL shipped as a resource), and an ETag/If-Match helper for
  optimistic locking.
- **`platform-security`** — the `@HasAuthority` meta-annotation, `PermissionRegistry`,
  the one API security chain plus the management-port chain, `ClaimsPrincipalConverter`,
  and the Cloudflare Access / OIDC / local-dev edges.
- **`platform-observability`** — the `Clock` bean (`platform.clock=system` by default),
  common metric tags, HTTP SLO histogram buckets, `ObservedAspect`, and the
  request-context MDC logging filter (pluggable `RequestContextContributor`s; the
  default adds `principal.subject` only).

## Schema migrations

The `Idempotency-Key` filter activates automatically once a `JdbcTemplate` bean is on
the context — typically via `spring-boot-starter-jdbc` plus a configured
`DataSource` — and `platform.web.idempotency.enabled` is not `false`. No `JdbcTemplate`
means no `IdempotencyStore`, which means the filter never registers: `@RequiresIdempotencyKey`
endpoints accept requests with no key. Confirm activation by checking for the
`idempotencyKeyFilter` bean, or logging `PlatformWebAutoConfiguration` at `DEBUG` during
startup.

`platform-web` (the `idempotency_keys` table) and `platform-security` (`roles` /
`role_permissions` / `user_roles`) each own and run their own schema migration, through
their own embedded Flyway instance and history table, independent of the application's
own migrations and of each other. Flyway is an optional dependency: add `flyway-core`
and `flyway-database-postgresql` to your application (nothing changes for a consumer
that doesn't) and set one property per module:

| Property | Values (default `validate`) | Effect |
| --- | --- | --- |
| `platform.web.schema.management` | `none` \| `validate` \| `migrate` | idempotency schema |
| `platform.security.schema.management` | `none` \| `validate` \| `migrate` | roles schema |

`validate` (the default, safe for normal application boot) fails the boot with a clear
message naming the property if a migration is pending. `migrate` runs pending
migrations — run it as its own migrate-as-job step before starting the application
(`--platform.web.schema.management=migrate --platform.security.schema.management=migrate`),
not as part of normal boot. `none` skips the check entirely. Each module's own schema
migration always completes before the application's own Flyway and before that
module's beans that read the schema at startup.

A project that already copied `V1__idempotency.sql` / `V1__roles.sql` into its own
Flyway migrations directory (the pre-0.3.0 instruction) is detected automatically: the
first `migrate` baselines at the version already applied instead of re-running (and
failing on) the `CREATE TABLE`.

A project that ALSO runs its own Flyway migrations against the same database (rather
than, like the examples, having none of its own) needs its own
`spring.flyway.baseline-on-migrate=true`: from the application's Flyway instance's
point of view, the schema is "non-empty with no history table" the first time it runs,
because the library tables were created by a different Flyway instance with a
different history table.

**Schema files are immutable once released**: a future change ships as `V2__...`,
never an edit to `V1`.

**Deprecated**: the old shared resource paths
([`platform-web/.../platform/schema/V1__idempotency.sql`](platform-web/src/main/resources/platform/schema/V1__idempotency.sql),
[`platform-security/.../platform/schema/V1__roles.sql`](platform-security/src/main/resources/platform/schema/V1__roles.sql))
are kept, unchanged, for one more release for projects still on the copy-in workflow,
but are no longer what the auto-migration above reads from (that's
`platform/web/schema/` and `platform/security/schema/` respectively) and will be
removed in a future release. New consumers should use the properties above instead of
copying anything.

## Selecting a security edge (platform-security)

Set `platform.security.edge` to exactly one of `cloudflare`, `oidc`, or `local`. There
is no default — an unset or unrecognized value refuses to boot
(`EdgeConfigurationGuard`), and `edge=local` additionally refuses to boot unless the
`local` or `test` Spring profile is active, so a copy-pasted local config can't reach
production silently.

| `edge` value | Use when | Extra required properties |
| --- | --- | --- |
| `cloudflare` | Behind Cloudflare Access | `platform.security.access.team-domain`, `platform.security.access.aud-tag` |
| `oidc` | Behind a generic OIDC-compliant identity provider | standard `spring.security.oauth2.resourceserver.jwt.*` properties |
| `local` | Local development / manual testing only | none — mints tokens itself via `LocalTokenMinter` against a committed dev JWK |

All three edges converge on the same `Converter<Jwt, AbstractAuthenticationToken>`
seam (`ClaimsPrincipalConverter`); nothing downstream of that converter — controllers,
`@HasAuthority` checks, services — changes based on which edge is active. A verified
claim is turned into an `AppPrincipal` by your own `PrincipalDirectory`
implementation, which this library never provides — it only calls it.

## Management port (platform-security)

The management chain (Actuator, on the internal `management.server.port`) permits
exactly the endpoint ids listed in `platform.security.management.permitted-endpoints`
— default `["health", "info", "prometheus"]` — with no authentication, and requires
authentication for every other endpoint.

The management port is expected to be network-restricted (reachable only from inside
the cluster/VPC, never exposed publicly). Adding a write-capable endpoint — for
example `durabletasks`, to reach the durable-tasks Actuator endpoint — to this list is
the operator's explicit choice, made only for a deployment where that restriction
genuinely holds:

```yaml
platform:
  security:
    management:
      permitted-endpoints: [health, info, prometheus, durabletasks]
```

## Examples

- [`examples/single-tenant`](examples/single-tenant) — the plain shape: a Spring Boot
  app wiring all four modules together with no tenant concept anywhere.
- [`examples/multi-tenant`](examples/multi-tenant) — the same shape plus the tenant
  pattern from [`docs/tenancy.md`](docs/tenancy.md): a `TenantId` type and an
  `AppPrincipal.tenantId` extension property, both defined entirely in the example's
  own code, never in this library.

Run either with `./gradlew :examples:single-tenant:bootRun` (or `multi-tenant`) against
a local Postgres, or `./gradlew :examples:single-tenant:test` to run its integration
test against a Testcontainers-managed one.

## Sampling (platform-observability)

Traces export at 100% from the application (`probability: 1.0`) — the collector is
where tail sampling happens (every error and every slow request kept, a sample of the
rest). Head-sampling in the application would drop a trace before the collector ever
saw it, which defeats keeping every error. This is configuration only: point your
OTLP exporter at a collector with tail sampling configured; no code in this library is
involved. A deployment without a tail-sampling collector sets a lower head-sampling
probability (e.g. `0.1`) and accepts the trade-off.

## Consume from GitHub Packages

Every module publishes independently under group `com.g33ry.platform` on tagged
releases (`v*` — see [`.github/workflows/publish.yml`](.github/workflows/publish.yml)).
There is no BOM: pin each module's version directly.

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        maven {
            url = uri("https://maven.pkg.github.com/G33RY/spring-platform")
            credentials {
                // GitHub Packages requires authentication even for public read access —
                // a personal access token with `read:packages` scope, or GITHUB_TOKEN in CI.
                username = providers.gradleProperty("gpr.user").getOrElse(System.getenv("GITHUB_ACTOR"))
                password = providers.gradleProperty("gpr.token").getOrElse(System.getenv("GITHUB_TOKEN"))
            }
        }
    }
}
```

```kotlin
// build.gradle.kts
dependencies {
    implementation("com.g33ry.platform:platform-core:<version>")
    implementation("com.g33ry.platform:platform-web:<version>")
    implementation("com.g33ry.platform:platform-observability:<version>")

    testImplementation(testFixtures("com.g33ry.platform:platform-observability:<version>")) // MutableClock
}
```

## Design

The full design rationale lives in
[`docs/adr/0001-design.md`](docs/adr/0001-design.md); the tenant-agnostic pattern is
explained in depth in [`docs/tenancy.md`](docs/tenancy.md). For working on this
repository, see [`AGENTS.md`](AGENTS.md).
