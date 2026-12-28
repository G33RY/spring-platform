# Advanced

Extension points, multi-instance behavior, tenancy, performance tuning, embedding
without Spring Boot, and a full worked-example walkthrough.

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
    implementation("hu.gergoimre.platform:platform-core:0.10.1")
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

## Worked example walkthrough

Both [`examples/single-tenant`](../examples/single-tenant) and
[`examples/multi-tenant`](../examples/multi-tenant) are complete, runnable Spring Boot
apps proving all four modules boot together. Read them side by side — the diff between
the two IS the tenancy pattern.

### Shared shape

Both apps have the identical structure: one permission enum + `PermissionSet` bean, one
`PrincipalDirectory` implementation, one controller, one `application.yml` plus a
`application-local.yml`, one
`ArchitectureTest`, one full-stack `@SpringBootTest` with Testcontainers Postgres.

<!-- include: examples/single-tenant/src/main/resources/application.yml -->
```yaml
spring:
  application:
    name: single-tenant-example
  datasource:
    url: jdbc:postgresql://localhost:5432/single_tenant
    username: postgres
    password: postgres
  # This app has no schema of its own - both its tables come from platform-web and
  # platform-security's own Flyway instances below, so the app's own Flyway is unused.
  flyway:
    enabled: false

platform:
  security:
    schema:
      management: migrate
  web:
    schema:
      management: migrate

management:
  server:
    port: 8081
  endpoints:
    web:
      exposure:
        include: health,info
```

The local development edge lives in `application-local.yml`, which only the `local`
profile reads (`bootRun` turns it on):

<!-- include: examples/single-tenant/src/main/resources/application-local.yml -->
```yaml
# Local development only (`./gradlew bootRun` turns this profile on). A deployment
# selects its real edge in its own configuration; with none, the app refuses to start.
platform:
  security:
    edge: local
```

`examples/multi-tenant`'s configuration is byte-for-byte identical except the
application name and database name — **no tenancy-related property exists anywhere in
configuration**; the entire pattern is application code.

### single-tenant: `GreetingController`

```kotlin
@RestController
@RequestMapping("/api/v1")
class GreetingController {
    @GetMapping("/greeting")
    @HasAuthority("app:greeting:read")
    fun greeting(principal: AppPrincipal): GreetingResponse = GreetingResponse("Hello, ${principal.subject}")
}
```

Provisions two callers in `InMemoryPrincipalDirectory`: a human (`demo@example.com`) and
a service client (`reporting-service`). `demo@example.com` additionally holds
`app:orders:charge` and `app:settings:manage`; `reporting-service` does not — so the app
also has two more endpoints demonstrating features this page's siblings cover in depth:
`OrdersController` (`POST /api/v1/orders/{id}/charge`, `@RequiresIdempotencyKey` — see
[Idempotency](guides/idempotency.md)) and `SettingsController` (`GET`/`PUT /api/v1/settings`,
`ETagSupport` — see [ETag](guides/etag.md)). Both are exercised end to end by
`OrdersControllerTest` and `SettingsControllerTest`, including the `403` a caller without
the right authority gets from `OrdersController` (see
[Authorization: Testing it](guides/authorization.md#testing-it)).

### multi-tenant: the same shape, plus three tenancy pieces

**`TenantId`** — defined entirely in application code:

```kotlin
@JvmInline
value class TenantId(val value: String)
```

**`AppPrincipal.tenantId`** — the one line that adds multi-tenancy on top of a
tenant-agnostic library:

```kotlin
val AppPrincipal.tenantId: TenantId
    get() = TenantId(requireAttribute("tenant"))
```

**`NotesController`** — scopes data by the verified principal's own tenant, never by a
request parameter (so tenant scoping can't be spoofed by the caller):

```kotlin
@RestController
@RequestMapping("/api/v1")
class NotesController(private val notes: TenantNotesRepository) {
    @GetMapping("/notes")
    @HasAuthority("app:notes:read")
    fun notes(principal: AppPrincipal): NotesResponse = NotesResponse(notes.findAllFor(principal.tenantId))
}
```

**`InMemoryPrincipalDirectory`** — sets the `tenant` attribute per principal:

```kotlin
AppPrincipal(
    subject = "acme-demo@example.com",
    kind = PrincipalKind.HUMAN,
    authorities = setOf(AppPermission.NOTES_READ.authority),
    attributes = mapOf("tenant" to "acme"),
)
```

### Integration tests

Both apps follow the identical Testcontainers pattern:

```kotlin
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("local")
@Testcontainers
class SingleTenantApplicationTest {
    @Autowired private lateinit var client: RestTestClient
    @Autowired private lateinit var localTokenMinter: LocalTokenMinter
    // ... @Container postgres, @DynamicPropertySource wiring ...
}
```

single-tenant's test asserts the subject echoes back correctly for both a human and a
service caller, and that an unprovisioned-but-validly-signed token gets `401` with
`code=auth.unauthorized`.

multi-tenant's test is the direct proof of tenant isolation:

<!-- include: examples/multi-tenant/src/test/kotlin/hu/gergoimre/platform/examples/multitenant/MultiTenantApplicationTest.kt#L30-L44 -->
```kotlin
    @Test
    fun `an acme caller sees only acme's notes`() {
        val token = localTokenMinter.mintForHuman("acme-demo@example.com")

        val response =
            client
                .get()
                .uri("/api/v1/notes")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.OK)
        assertThat(response.responseBody).contains("Acme").doesNotContain("Globex")
    }
```

### Run them

```bash
docker run -d --name single-tenant-db -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=single_tenant -p 5432:5432 postgres:17-alpine
./gradlew :examples:single-tenant:bootRun

# in another terminal, against multi_tenant on the same or another Postgres:
./gradlew :examples:multi-tenant:bootRun

# integration tests need no external Postgres - Testcontainers manages its own:
./gradlew :examples:single-tenant:test
./gradlew :examples:multi-tenant:test
```

### `ArchitectureTest` — both examples

Identical structure in both examples, importing each one's own package — the real file
from single-tenant:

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
