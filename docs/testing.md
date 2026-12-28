# Test your application

spring-platform ships test fixtures so a test can control time, mint real tokens and
check your own architecture. On this page you'll use them in unit tests, full-stack
Testcontainers tests and structural tests, with a worked example for each layer.

## What's shipped

| Fixture | From | Use for |
| --- | --- | --- |
| `MutableClock` | `platform-observability` testFixtures | Any test that needs to control "now" — TTL expiry, key rotation, timestamp assertions. |
| `PlatformSecurityArchRules` | `platform-security` testFixtures | Structural checks over your own app's compiled classes (JWT types stay at the edge, no raw `@PreAuthorize`). |
| `LocalTokenMinter` | `platform-security` main (autowired when `edge=local` and the `local` or `test` profile is active) | Minting real, signed JWTs in an integration test with no external identity provider. |

```kotlin
dependencies {
    testImplementation(testFixtures("hu.gergoimre.platform:platform-observability:<version>"))
    testImplementation(testFixtures("hu.gergoimre.platform:platform-security:<version>"))
}
```

## Deterministic clock in tests

```kotlin
@TestConfiguration
class ClockTestConfiguration {
    @Bean
    @Primary
    fun clock(): MutableClock = MutableClock()
}
```

```kotlin
@Autowired lateinit var clock: MutableClock

@BeforeEach
fun setUp() {
    clock.fixedAt(Instant.parse("2026-08-28T12:00:00Z"))
}

@Test
fun `an idempotency record expires after its TTL`() {
    // ... POST with Idempotency-Key: k1 ...
    clock.advance(Duration.ofHours(24).plusSeconds(1))
    // ... same key now reprocesses instead of replaying ...
}
```

A plain unit test that only needs one fixed instant can just pass `Clock.fixed(...)`
directly — reach for `MutableClock` when a test needs to advance time across a sequence
of operations. See [Clock discipline](guides/clock.md).

> [!TIP]
> Freezing time does not lock you out of your own endpoints: the `local`, `cloudflare`
> and `composite` edges judge token expiry by the same injected `Clock` that
> `LocalTokenMinter` stamps tokens with. A token minted while the clock is frozen at any
> instant is accepted, and expires when you `advance` past its lifetime.

The `oidc` edge's decoder is built by Spring Boot from `issuer-uri` and uses the system
clock; tests run on the `local` edge anyway.

## Integration tests with Testcontainers

The pattern both worked examples use — a real Postgres per test class, dynamic
datasource properties, `local` edge for token minting. The real file, in full, from
[`examples/single-tenant`](../examples/single-tenant):

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/SingleTenantApplicationTest.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.client.RestTestClient
import org.springframework.test.web.servlet.client.returnResult
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("local")
@Testcontainers
class SingleTenantApplicationTest {
    @Autowired
    private lateinit var client: RestTestClient

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Test
    fun `boots and serves the greeting endpoint for an authorized principal`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")

        val response =
            client
                .get()
                .uri("/api/v1/greeting")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.OK)
        assertThat(response.responseBody).contains("demo@example.com")
    }

    @Test
    fun `serves the greeting endpoint for an authorized service client`() {
        val token = localTokenMinter.mintForService("reporting-service")

        val response =
            client
                .get()
                .uri("/api/v1/greeting")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.OK)
        assertThat(response.responseBody).contains("reporting-service")
    }

    @Test
    fun `rejects a request with no token`() {
        val response =
            client
                .get()
                .uri("/api/v1/greeting")
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `rejects a token for a caller not provisioned in this application`() {
        val token = localTokenMinter.mintForHuman("nobody@example.com")

        val response =
            client
                .get()
                .uri("/api/v1/greeting")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(response.responseHeaders.contentType?.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue()
        assertThat(response.responseBody).contains("auth.unauthorized")
    }

    private companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")

        @DynamicPropertySource
        @JvmStatic
        fun postgresProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgres::getJdbcUrl)
            registry.add("spring.datasource.username", postgres::getUsername)
            registry.add("spring.datasource.password", postgres::getPassword)
        }
    }
}
```

Required test dependencies (versions come from `spring-boot-dependencies`, which manages
Testcontainers 2.x):

```kotlin
testImplementation("org.springframework.boot:spring-boot-starter-test")
testImplementation("org.springframework.boot:spring-boot-resttestclient")
testImplementation("org.springframework.boot:spring-boot-testcontainers")
testImplementation("org.testcontainers:testcontainers-postgresql")
testImplementation("org.testcontainers:testcontainers-junit-jupiter")
```

Testcontainers 2.x names its modules `testcontainers-postgresql` and
`testcontainers-junit-jupiter` (1.x used `postgresql` and `junit-jupiter`), and
`PostgreSQLContainer` lives in `org.testcontainers.postgresql`. The HTTP client is
`RestTestClient` via `@AutoConfigureRestTestClient`: Boot 4.2 deprecates
`TestRestTemplate`.

## Testing exception rendering

Build your `JsonMapper` explicitly — a bare `JsonMapper()` silently breaks
`FrameworkExceptionHandler` assertions (see the gotcha in
[Errors and Problems](guides/errors-and-problems.md#behaviour-under-failure)):

```kotlin
val objectMapper = JsonMapper.builder()
    .addModule(KotlinModule.Builder().build())
    .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
    .build()

mockMvc.perform(get("/api/v1/orders/does-not-exist"))
    .andExpect(status().isNotFound)
    .andExpect(jsonPath("$.code").value("orders.not_found"))
```

(Real endpoint and error code — see [`OrdersController`](guides/idempotency.md#how) and
[Errors and Problems: throwing a domain error](guides/errors-and-problems.md#throwing-a-domain-error).)

## Testing authorization structurally

The real file from
[`examples/single-tenant`](../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/ArchitectureTest.kt)
— substitute your own package for `hu.gergoimre.platform.examples.singletenant`:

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

## Testing idempotency directly against the store

Seeding a row directly (bypassing HTTP) is often the fastest way to set up an
in-progress/expired-row scenario:

```kotlin
store.begin(
    IdempotencyScope(key = "key-4", principalSubject = "human:alice@example.com", endpoint = "com.acme.OrdersController#charge"),
    requestHash = "some-hash",
    now = clock.instant(),
    ttl = Duration.ofHours(24),
)
// a request with the same key now sees IdempotencyBeginResult.InProgress -> 409
```

## Testing money and cursors (pure unit tests, no Spring context needed)

```kotlin
assertThat(Money(BigDecimal("1.10"), CurrencyCode.USD)).isEqualTo(Money(BigDecimal("1.1"), CurrencyCode.USD))

val codec = CursorCodec(currentKey = ByteArray(32) { it.toByte() }) // any 32+ bytes in a test
val cursor = codec.encode(mapOf("id" to "42"))
assertThat(codec.decode(cursor)).isEqualTo(mapOf("id" to "42"))
```

`platform-core` has zero Spring dependency — none of its types need a Spring context to
test.

## CI note

This repository's own host is memory-constrained: run one Gradle invocation at a time,
and `./gradlew --stop` between a long compile phase and a long test phase if you're
working in this repo itself (see [`AGENTS.md`](../AGENTS.md)). This doesn't apply to a
consuming project unless it inherits the same constraint.

## Next steps

- [Get the time from the Clock](guides/clock.md): the full `MutableClock` API.
- [Protect endpoints with permissions](guides/authorization.md#platformsecurityarchrules):
  the `PlatformSecurityArchRules` in detail.
- [Tour the two example apps](tutorial/example-apps.md): the two examples' complete test
  suites.
