# Tour the two example apps

[`examples/single-tenant`](../../examples/single-tenant) and
[`examples/multi-tenant`](../../examples/multi-tenant) are complete, runnable Spring Boot
apps proving all four modules boot together. Read them side by side: the diff between
the two IS the tenancy pattern.

On this page you'll see the shape both apps share, the three pieces multi-tenant adds,
how each is tested, and how to run them.

## Shared shape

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

## single-tenant: `GreetingController`

```kotlin
@RestController
@RequestMapping("/api/v1")
class GreetingController {
    @GetMapping("/greeting")
    @HasAuthority("app:greeting:read")
    fun greeting(principal: AppPrincipal): GreetingResponse = GreetingResponse("Hello, ${principal.subject}")
}
```

`InMemoryPrincipalDirectory` provisions two callers: a human (`demo@example.com`) and a
service client (`reporting-service`). `demo@example.com` additionally holds
`app:orders:charge` and `app:settings:manage`; `reporting-service` does not.

So the app also has two more endpoints demonstrating features the guides cover in depth:

- `OrdersController` (`POST /api/v1/orders/{id}/charge`, `@RequiresIdempotencyKey`): see
  [Idempotency](../guides/idempotency.md).
- `SettingsController` (`GET`/`PUT /api/v1/settings`, `ETagSupport`): see
  [ETag](../guides/etag.md).

Both are exercised end to end by `OrdersControllerTest` and `SettingsControllerTest`,
including the `403` a caller without the right authority gets from `OrdersController`
(see [Authorization: Testing it](../guides/authorization.md#testing-it)).

## multi-tenant: the same shape, plus three tenancy pieces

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

## Integration tests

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

## Run them

```bash
docker run -d --name single-tenant-db -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=single_tenant -p 5432:5432 postgres:17-alpine
./gradlew :examples:single-tenant:bootRun

# in another terminal, against multi_tenant on the same or another Postgres:
./gradlew :examples:multi-tenant:bootRun

# integration tests need no external Postgres - Testcontainers manages its own:
./gradlew :examples:single-tenant:test
./gradlew :examples:multi-tenant:test
```

## `ArchitectureTest` — both examples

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

## Next steps

- [Build a multi-tenant app](../tenancy.md): the full tenancy pattern multi-tenant
  demonstrates, including the Postgres row-level-security recipe.
- [Test your application](../testing.md): the fixtures and test patterns both apps use.
- [Choose an authentication edge](../guides/authentication.md): move off the local edge
  both apps run with.
