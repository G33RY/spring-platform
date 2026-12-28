package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.HttpStatus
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
class MultiTenantApplicationTest {
    @Autowired
    private lateinit var client: RestTestClient

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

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

    @Test
    fun `a globex caller sees a disjoint set of notes from acme`() {
        val token = localTokenMinter.mintForHuman("globex-demo@example.com")

        val response =
            client
                .get()
                .uri("/api/v1/notes")
                .headers { it.setBearerAuth(token) }
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.OK)
        assertThat(response.responseBody).contains("Globex").doesNotContain("Acme")
    }

    @Test
    fun `rejects a request with no token`() {
        val response =
            client
                .get()
                .uri("/api/v1/notes")
                .exchange()
                .returnResult<String>()

        assertThat(response.status).isEqualTo(HttpStatus.UNAUTHORIZED)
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
