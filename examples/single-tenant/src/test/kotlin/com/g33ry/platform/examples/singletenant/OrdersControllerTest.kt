package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.security.edge.LocalTokenMinter
import io.micrometer.core.instrument.MeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.TestRestTemplate
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID

/**
 * Exercises the Idempotency-Key filter against a real endpoint - see
 * docs/guides/idempotency.md - and the @Observed annotation - see
 * docs/guides/observability.md.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("local")
@Testcontainers
class OrdersControllerTest {
    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Autowired
    private lateinit var meterRegistry: MeterRegistry

    private fun jsonHeaders(token: String): HttpHeaders =
        HttpHeaders().apply {
            setBearerAuth(token)
            contentType = MediaType.APPLICATION_JSON
        }

    @Test
    fun `a retry with the same key and body replays the original response`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val headers = jsonHeaders(token).apply { set("Idempotency-Key", UUID.randomUUID().toString()) }
        val body = HttpEntity("""{"amount":1000}""", headers)

        val first = restTemplate.exchange("/api/v1/orders/1/charge", HttpMethod.POST, body, String::class.java)
        assertThat(first.statusCode).isEqualTo(HttpStatus.OK)

        val second = restTemplate.exchange("/api/v1/orders/1/charge", HttpMethod.POST, body, String::class.java)
        assertThat(second.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(second.headers.getFirst("Idempotent-Replayed")).isEqualTo("true")
        assertThat(second.body).isEqualTo(first.body)
    }

    @Test
    fun `the same key with a different body is rejected as a payload mismatch`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val headers = jsonHeaders(token).apply { set("Idempotency-Key", UUID.randomUUID().toString()) }

        restTemplate.exchange(
            "/api/v1/orders/2/charge",
            HttpMethod.POST,
            HttpEntity("""{"amount":1000}""", headers),
            String::class.java,
        )
        val second =
            restTemplate.exchange(
                "/api/v1/orders/2/charge",
                HttpMethod.POST,
                HttpEntity("""{"amount":2000}""", headers),
                String::class.java,
            )

        assertThat(second.statusCode).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(second.body).contains("request.idempotency_payload_mismatch")
    }

    @Test
    fun `a missing Idempotency-Key header is rejected`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val response =
            restTemplate.exchange(
                "/api/v1/orders/3/charge",
                HttpMethod.POST,
                HttpEntity("""{"amount":1000}""", jsonHeaders(token)),
                String::class.java,
            )

        assertThat(response.statusCode).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.body).contains("request.idempotency_key_required")
    }

    @Test
    fun `a caller without the charge authority is forbidden`() {
        val token = localTokenMinter.mintForService("reporting-service")
        val headers = jsonHeaders(token).apply { set("Idempotency-Key", UUID.randomUUID().toString()) }

        val response =
            restTemplate.exchange(
                "/api/v1/orders/4/charge",
                HttpMethod.POST,
                HttpEntity("""{"amount":1000}""", headers),
                String::class.java,
            )

        assertThat(response.statusCode).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(response.body).contains("auth.forbidden")
        // @HasAuthority is method security: the denial is an AccessDeniedException thrown
        // inside the controller call, rendered by FrameworkExceptionHandler.onDenied() -
        // not by this app's CustomAccessDeniedConfiguration override, which only applies
        // to a denial at the filter-chain level. See CustomAccessDeniedConfigurationTest
        // and docs/guides/overriding-beans.md.
    }

    @Test
    fun `looking up an unknown order returns a not-found domain error`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")

        val response =
            restTemplate.exchange(
                "/api/v1/orders/does-not-exist",
                HttpMethod.GET,
                HttpEntity<Void>(jsonHeaders(token)),
                String::class.java,
            )

        assertThat(response.statusCode).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(response.body).contains("orders.not_found").contains("does-not-exist")
    }

    @Test
    fun `charging a non-positive amount is rejected with the overridden error message`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val headers = jsonHeaders(token).apply { set("Idempotency-Key", UUID.randomUUID().toString()) }

        val response =
            restTemplate.exchange(
                "/api/v1/orders/5/charge",
                HttpMethod.POST,
                HttpEntity("""{"amount":0}""", headers),
                String::class.java,
            )

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(response.body).contains("orders.invalid_amount").contains("Charge amount must be positive")
    }

    @Test
    fun `a charge is observed as an orders_charge timer`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val headers = jsonHeaders(token).apply { set("Idempotency-Key", UUID.randomUUID().toString()) }

        restTemplate.exchange(
            "/api/v1/orders/6/charge",
            HttpMethod.POST,
            HttpEntity("""{"amount":1000}""", headers),
            String::class.java,
        )

        assertThat(meterRegistry.find("orders.charge").timer()).isNotNull()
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
