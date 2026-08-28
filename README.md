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
- **`platform-web`** *(coming in a follow-up PR)* — `Problems` (RFC 9457), the
  three-tier `FrameworkExceptionHandler`, Jackson defaults, the `AppPrincipal` argument
  resolver, the Idempotency-Key filter, and an ETag/If-Match helper.
- **`platform-security`** *(coming in a follow-up PR)* — the `@HasAuthority`
  meta-annotation, `PermissionRegistry`, the one API security chain plus the
  management-port chain, `ClaimsPrincipalConverter`, and the Cloudflare Access / OIDC /
  local-dev edges.
- **`platform-observability`** *(coming in a follow-up PR)* — the `Clock` bean, common
  metric tags, HTTP SLO histogram buckets, `ObservedAspect`, and the MDC logging filter.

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
}
```

## Design

The full design rationale lives in
[`docs/adr/0001-design.md`](docs/adr/0001-design.md). For working on this repository,
see [`AGENTS.md`](AGENTS.md).
