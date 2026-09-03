package com.g33ry.platform.examples.multitenant

import com.g33ry.platform.security.edge.LocalTokenMinter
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
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureTestRestTemplate
@ActiveProfiles("local")
@Testcontainers
class MultiTenantApplicationTest {
    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Test
    fun `an acme caller sees only acme's notes`() {
        val token = localTokenMinter.mintForHuman("acme-demo@example.com")
        val headers = HttpHeaders().apply { setBearerAuth(token) }

        val response =
            restTemplate.exchange("/api/v1/notes", HttpMethod.GET, HttpEntity<Void>(headers), String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).contains("Acme").doesNotContain("Globex")
    }

    @Test
    fun `a globex caller sees a disjoint set of notes from acme`() {
        val token = localTokenMinter.mintForHuman("globex-demo@example.com")
        val headers = HttpHeaders().apply { setBearerAuth(token) }

        val response =
            restTemplate.exchange("/api/v1/notes", HttpMethod.GET, HttpEntity<Void>(headers), String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).contains("Globex").doesNotContain("Acme")
    }

    @Test
    fun `rejects a request with no token`() {
        val response = restTemplate.getForEntity("/api/v1/notes", String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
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
