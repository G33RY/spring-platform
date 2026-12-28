package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.security.edge.LocalTokenMinter
import io.micrometer.core.instrument.MeterRegistry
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
import org.springframework.test.web.servlet.client.EntityExchangeResult
import org.springframework.test.web.servlet.client.RestTestClient
import org.springframework.test.web.servlet.client.returnResult
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID

/**
 * Exercises the Idempotency-Key filter against a real endpoint - see
 * docs/guides/idempotency.md - and the @Observed annotation - see
 * docs/guides/observability.md.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("local")
@Testcontainers
class OrdersControllerTest {
    @Autowired
    private lateinit var client: RestTestClient

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Autowired
    private lateinit var meterRegistry: MeterRegistry

    private fun charge(
        orderId: String,
        token: String,
        body: String,
        idempotencyKey: String?,
    ): EntityExchangeResult<String> =
        client
            .post()
            .uri("/api/v1/orders/{id}/charge", orderId)
            .headers { headers ->
                headers.setBearerAuth(token)
                idempotencyKey?.let { headers.set("Idempotency-Key", it) }
            }.contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .exchange()
            .returnResult<String>()

    @Test
    fun `a retry with the same key and body replays the original response`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val key = UUID.randomUUID().toString()

        val first = charge("1", token, """{"amount":1000}""", key)
        assertThat(first.status).isEqualTo(HttpStatus.OK)

        val second = charge("1", token, """{"amount":1000}""", key)
        assertThat(second.status).isEqualTo(HttpStatus.OK)
        assertThat(second.responseHeaders.getFirst("Idempotent-Replayed")).isEqualTo("true")
        assertThat(second.responseBody).isEqualTo(first.responseBody)
    }

    @Test
    fun `the same key with a different body is rejected as a payload mismatch`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val key = UUID.randomUUID().toString()

        charge("2", token, """{"amount":1000}""", key)
        val second = charge("2", token, """{"amount":2000}""", key)

        assertThat(second.status).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(second.responseBody).contains("request.idempotency_payload_mismatch")
    }

    @Test
    fun `a missing Idempotency-Key header is rejected`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")

        val response = charge("3", token, """{"amount":1000}""", idempotencyKey = null)

        assertThat(response.status).isEqualTo(HttpStatus.BAD_REQUEST)
        assertThat(response.responseBody).contains("request.idempotency_key_required")
    }

    @Test
    fun `a caller without the charge authority is forbidden`() {
        val token = localTokenMinter.mintForService("reporting-service")

        val response = charge("4", token, """{"amount":1000}""", UUID.randomUUID().toString())

        assertThat(response.status).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(response.responseBody).contains("auth.forbidden")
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
            client
                .get()
                .uri("/api/v1/orders/does-not-exist")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(response.responseBody).contains("orders.not_found").contains("does-not-exist")
    }

    @Test
    fun `an unknown route and a wrong method keep their status and get a code`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")

        val unknown =
            client
                .get()
                .uri("/api/v1/no-such-endpoint")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()
        val wrongMethod =
            client
                .delete()
                .uri("/api/v1/orders/1/charge")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(unknown.status).isEqualTo(HttpStatus.NOT_FOUND)
        assertThat(unknown.responseBody).contains("request.not_found")
        assertThat(wrongMethod.status).isEqualTo(HttpStatus.METHOD_NOT_ALLOWED)
        assertThat(wrongMethod.responseBody).contains("request.method_not_allowed")
        assertThat(wrongMethod.responseHeaders.getFirst("Allow")).contains("POST")
    }

    @Test
    fun `charging a non-positive amount is rejected with the overridden error message`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")

        val response = charge("5", token, """{"amount":0}""", UUID.randomUUID().toString())

        assertThat(response.status).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(response.responseBody).contains("orders.invalid_amount").contains("Charge amount must be positive")
    }

    @Test
    fun `a charge is observed as an orders_charge timer`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")

        charge("6", token, """{"amount":1000}""", UUID.randomUUID().toString())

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
