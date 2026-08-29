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

## Applying the idempotency schema

The `Idempotency-Key` filter activates automatically once a `JdbcTemplate` bean is on
the context — typically via `spring-boot-starter-jdbc` plus a configured
`DataSource` — and `platform.web.idempotency.enabled` is not `false`. No `JdbcTemplate`
means no `IdempotencyStore`, which means the filter never registers: `@RequiresIdempotencyKey`
endpoints accept requests with no key. Confirm activation by checking for the
`idempotencyKeyFilter` bean, or logging `PlatformWebAutoConfiguration` at `DEBUG` during
startup.

`platform-web` ships the `idempotency_keys` table backing its default
`IdempotencyStore` as a plain, versioned resource at
[`platform-web/src/main/resources/platform/schema/V1__idempotency.sql`](platform-web/src/main/resources/platform/schema/V1__idempotency.sql),
rather than running its own migration. Copy it into your own Flyway migrations
directory, renaming to fit your own numbering:

```bash
cp <path-to>/platform-web/src/main/resources/platform/schema/V1__idempotency.sql \
   src/main/resources/db/migration/
```

**Schema files are immutable once released**: a future change ships as `V2__...`,
never an edit to `V1`.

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
