package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.client.RestTestClient
import org.springframework.test.web.servlet.client.returnResult
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors

/** Exercises ETagSupport's If-Match optimistic locking against a real endpoint - see docs/guides/etag.md. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("local")
@Testcontainers
class SettingsControllerTest {
    @Autowired
    private lateinit var client: RestTestClient

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    private fun authenticate(headers: HttpHeaders) {
        headers.setBearerAuth(localTokenMinter.mintForHuman("demo@example.com"))
    }

    @Test
    fun `a write with the current ETag as If-Match succeeds`() {
        val get =
            client
                .get()
                .uri("/api/v1/settings")
                .headers(::authenticate)
                .exchange()
                .returnResult<String>()
        val etag = checkNotNull(get.responseHeaders.eTag)

        val put =
            client
                .put()
                .uri("/api/v1/settings")
                .headers(::authenticate)
                .header(HttpHeaders.IF_MATCH, etag)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""{"message":"Updated"}""")
                .exchange()
                .returnResult<String>()

        assertThat(put.status).isEqualTo(HttpStatus.OK)
        assertThat(put.responseBody).contains("Updated")
    }

    @Test
    fun `a write with a stale If-Match is rejected as a version conflict`() {
        val put =
            client
                .put()
                .uri("/api/v1/settings")
                .headers(::authenticate)
                .header(HttpHeaders.IF_MATCH, "\"999\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""{"message":"Updated"}""")
                .exchange()
                .returnResult<String>()

        assertThat(put.status).isEqualTo(HttpStatus.CONFLICT)
        assertThat(put.responseBody).contains("web.etag.version_mismatch")
    }

    @Test
    fun `a write without If-Match is rejected as precondition required`() {
        val put =
            client
                .put()
                .uri("/api/v1/settings")
                .headers(::authenticate)
                .contentType(MediaType.APPLICATION_JSON)
                .body("""{"message":"Updated"}""")
                .exchange()
                .returnResult<String>()

        assertThat(put.status).isEqualTo(HttpStatus.PRECONDITION_REQUIRED)
        assertThat(put.responseBody).contains("web.etag.if_match_required")
    }

    @Test
    fun `two concurrent writes with the same valid If-Match - only one succeeds`() {
        val get =
            client
                .get()
                .uri("/api/v1/settings")
                .headers(::authenticate)
                .exchange()
                .returnResult<String>()
        val etag = checkNotNull(get.responseHeaders.eTag)
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)

        val results =
            listOf(1, 2)
                .map {
                    executor.submit<HttpStatusCode> {
                        barrier.await()
                        client
                            .put()
                            .uri("/api/v1/settings")
                            .headers(::authenticate)
                            .header(HttpHeaders.IF_MATCH, etag)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("""{"message":"Concurrent"}""")
                            .exchange()
                            .returnResult<String>()
                            .status
                    }
                }.map { it.get() }
        executor.shutdown()

        assertThat(results).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT)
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
