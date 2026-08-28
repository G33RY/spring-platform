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
- **`platform-security`** *(coming in a follow-up PR)* — the `@HasAuthority`
  meta-annotation, `PermissionRegistry`, the one API security chain plus the
  management-port chain, `ClaimsPrincipalConverter`, and the Cloudflare Access / OIDC /
  local-dev edges.
- **`platform-observability`** — the `Clock` bean (`platform.clock=system` by default),
  common metric tags, HTTP SLO histogram buckets, `ObservedAspect`, and the
  request-context MDC logging filter (pluggable `RequestContextContributor`s; the
  default adds `principal.subject` only).

## Applying the idempotency schema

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
[`docs/adr/0001-design.md`](docs/adr/0001-design.md). For working on this repository,
see [`AGENTS.md`](AGENTS.md).
