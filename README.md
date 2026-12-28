# spring-platform

[![CI](https://github.com/G33RY/spring-platform/actions/workflows/ci.yml/badge.svg)](https://github.com/G33RY/spring-platform/actions/workflows/ci.yml)
[![Version](https://img.shields.io/badge/version-0.10.1-blue)](CHANGELOG.md)
[![License](https://img.shields.io/badge/license-Apache%202.0-informational)](https://www.apache.org/licenses/LICENSE-2.0)

Four small Kotlin / Spring Boot library artifacts that my backend projects use: a tenant-agnostic core, a web layer, a security edge, and
observability wiring. All four share one version and are published together to GitHub Packages.
Full documentation lives in [`docs/`](docs/index.md); this page is the ten-minute quick
start. [`docs/kotlin-backend-foundation.md`](docs/kotlin-backend-foundation.md) is the
reference guide for generating a new backend project on these libraries.

## Quick start

Requires Java 25, Spring Boot 4.2.x and Kotlin 2.5 or newer. Add the modules you need
(there is no BOM — pin each version directly):

```kotlin
dependencies {
    implementation("hu.gergoimre.platform:platform-core:0.10.1")
    implementation("hu.gergoimre.platform:platform-web:0.10.1")
    implementation("hu.gergoimre.platform:platform-security:0.10.1")
    implementation("hu.gergoimre.platform:platform-observability:0.10.1")
}
```

One property, to select the local-dev security edge:

```yaml
platform:
  security:
    edge: local
```

One endpoint:

```kotlin
@RestController
@RequestMapping("/api/v1")
class GreetingController {
    @GetMapping("/greeting")
    @HasAuthority("app:greeting:read")
    fun greeting(principal: AppPrincipal): String = "Hello, ${principal.subject}"
}
```

Run it, mint yourself a local dev token, call it:

```bash
./gradlew bootRun
curl -H "Authorization: Bearer $(...)" http://localhost:8080/api/v1/greeting
```

**Full walkthrough, including GitHub Packages credentials, a `PrincipalDirectory`, and
what you should see at each step**: [`docs/getting-started.md`](docs/getting-started.md).

## Modules

- **`platform-core`** — no Spring dependency at all. `ErrorType`/`PlatformException`
  (the shared error contract), `Permission`/`PrincipalKind`/`AppPrincipal` (the shared
  authorization contract), `Money` with explicit rounding, division and `ExchangeRate`
  conversion, a keyset `Cursor` (HMAC-signed, with a key-rotation
  seam), `DomainEvent`, `deterministicId`, and the `Identifier` JDBC helper for id value
  classes.
- **`platform-web`** — `Problems` (RFC 9457 `ProblemDetail`), the three-tier
  `FrameworkExceptionHandler`, Jackson defaults (non-null, ISO dates, tolerant reader,
  `Money` as `{"amount","currency"}`),
  the `AppPrincipal` argument resolver, the `Idempotency-Key` filter (with JSON and
  multipart payload-mismatch detection, a JDBC `IdempotencyStore`, and its own schema
  migration), and an ETag/If-Match helper for optimistic locking.
- **`platform-security`** — the `@HasAuthority` meta-annotation, `PermissionRegistry`,
  the one API security chain plus the management-port chain, `ClaimsPrincipalConverter`,
  the Cloudflare Access / OIDC / local-dev / composite (Cloudflare + Google identity
  token) edges, and its own schema migration for
  `roles`/`role_permissions`/`user_roles`. Servlet (Spring MVC) applications only: a
  WebFlux application refuses to start.
- **`platform-observability`** — the `Clock` bean (the system clock in `platform.clock.zone`, UTC by default),
  common metric tags, HTTP SLO histogram buckets, `ObservedAspect`, and the
  request-context MDC logging filter (pluggable `RequestContextContributor`s; the
  default adds `principal.subject` only).

## Feature map

Every feature this library has, linked to the page that covers it in full — why it
exists, how to use it with real code, every config option, what happens on failure, and
how to test it.

| Feature | Module | Page |
| --- | --- | --- |
| Errors: `ErrorType`, `PlatformException`, `Problems`, `FrameworkExceptionHandler` | core, web | [`guides/errors-and-problems.md`](docs/guides/errors-and-problems.md) |
| `Money` | core | [`guides/money.md`](docs/guides/money.md) |
| Keyset pagination: `Cursor` / `CursorCodec` | core | [`guides/pagination.md`](docs/guides/pagination.md) |
| `DomainEvent`, `deterministicId`, `Identifier` | core | [`guides/domain-events-and-ids.md`](docs/guides/domain-events-and-ids.md) |
| Clock discipline, `MutableClock` | observability | [`guides/clock.md`](docs/guides/clock.md) |
| Authentication: `AppPrincipal`, edges (Cloudflare/OIDC/local/composite), `PrincipalDirectory` | core, security | [`guides/authentication.md`](docs/guides/authentication.md) |
| Authorization: `@HasAuthority`, `PermissionRegistry`, roles schema, chains, CORS | security | [`guides/authorization.md`](docs/guides/authorization.md) |
| `Idempotency-Key` filter | web | [`guides/idempotency.md`](docs/guides/idempotency.md) |
| ETag / `If-Match` optimistic locking | web | [`guides/etag.md`](docs/guides/etag.md) |
| Metric tags, SLO buckets, `ObservedAspect`, MDC request context | observability | [`guides/observability.md`](docs/guides/observability.md) |
| Schema migrations (`platform.web.schema.management`, `platform.security.schema.management`) | web, security | [`guides/schema-migrations.md`](docs/guides/schema-migrations.md) |
| Overriding any auto-configured bean | all | [`guides/overriding-beans.md`](docs/guides/overriding-beans.md) |
| Tenancy (single- vs. multi-tenant) | — | [`docs/tenancy.md`](docs/tenancy.md) |
| Every property, every type | — | [`reference/configuration.md`](docs/reference/configuration.md), [`reference/api.md`](docs/reference/api.md), [`reference/schema.md`](docs/reference/schema.md) |

## Which page should I read?

| You are... | Start with |
| --- | --- |
| New to this library | [`docs/getting-started.md`](docs/getting-started.md), then [`docs/concepts.md`](docs/concepts.md) |
| Adding a specific feature to an existing app | The feature map above |
| Looking for an exact property, type, or table | [`docs/reference/`](docs/reference/) |
| Deploying or operating a service that uses this library | [`docs/operations.md`](docs/operations.md) |
| Writing tests against a service that uses this library | [`docs/testing.md`](docs/testing.md) |
| Debugging an exact error message | [`docs/troubleshooting.md`](docs/troubleshooting.md) |
| Wondering why a design decision was made | [`docs/faq.md`](docs/faq.md), [`docs/adr/0001-design.md`](docs/adr/0001-design.md) |
| Building a multi-tenant app on top of this library | [`docs/tenancy.md`](docs/tenancy.md) |
| Contributing to this repository itself | [`AGENTS.md`](AGENTS.md) |

## Examples

- [`examples/single-tenant`](examples/single-tenant) — the plain shape: a Spring Boot
  app wiring all four modules together with no tenant concept anywhere.
- [`examples/multi-tenant`](examples/multi-tenant) — the same shape plus the tenant
  pattern from [`docs/tenancy.md`](docs/tenancy.md): a `TenantId` type and an
  `AppPrincipal.tenantId` extension property, both defined entirely in the example's
  own code, never in this library.

Run either with `./gradlew :examples:single-tenant:bootRun` (or `multi-tenant`) against
a local Postgres, or `./gradlew :examples:single-tenant:test` to run its integration
test against a Testcontainers-managed one. Full walkthrough of both:
[`docs/advanced.md#worked-example-walkthrough`](docs/advanced.md#worked-example-walkthrough).

## Consume from GitHub Packages

Every module publishes independently under group `hu.gergoimre.platform` on tagged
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

Full install instructions, including a working `application.yml` and first-run
checklist: [`docs/getting-started.md`](docs/getting-started.md).

## Design

The full design rationale lives in
[`docs/adr/0001-design.md`](docs/adr/0001-design.md); the tenant-agnostic pattern is
explained in depth in [`docs/tenancy.md`](docs/tenancy.md). For working on this
repository (build, test, release conventions), see [`AGENTS.md`](AGENTS.md). See
[`CHANGELOG.md`](CHANGELOG.md) for release history.
