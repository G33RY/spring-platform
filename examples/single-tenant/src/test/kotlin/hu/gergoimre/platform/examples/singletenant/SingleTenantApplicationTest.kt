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
