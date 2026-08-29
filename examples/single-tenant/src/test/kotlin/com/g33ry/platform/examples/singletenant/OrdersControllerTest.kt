package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.security.edge.LocalTokenMinter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.client.TestRestTemplate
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

/** Exercises the Idempotency-Key filter against a real endpoint - see docs/guides/idempotency.md. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
@Testcontainers
class OrdersControllerTest {
    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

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

        assertThat(second.statusCode).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY)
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
