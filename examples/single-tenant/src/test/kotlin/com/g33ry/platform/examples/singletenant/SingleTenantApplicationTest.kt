package com.g33ry.platform.examples.singletenant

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
import org.springframework.http.MediaType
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
class SingleTenantApplicationTest {
    @Autowired
    private lateinit var restTemplate: TestRestTemplate

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Test
    fun `boots and serves the greeting endpoint for an authorized principal`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val headers = HttpHeaders().apply { setBearerAuth(token) }

        val response =
            restTemplate.exchange("/api/v1/greeting", HttpMethod.GET, HttpEntity<Void>(headers), String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).contains("demo@example.com")
    }

    @Test
    fun `serves the greeting endpoint for an authorized service client`() {
        val token = localTokenMinter.mintForService("reporting-service")
        val headers = HttpHeaders().apply { setBearerAuth(token) }

        val response =
            restTemplate.exchange("/api/v1/greeting", HttpMethod.GET, HttpEntity<Void>(headers), String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        assertThat(response.body).contains("reporting-service")
    }

    @Test
    fun `rejects a request with no token`() {
        val response = restTemplate.getForEntity("/api/v1/greeting", String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
    }

    @Test
    fun `rejects a token for a caller not provisioned in this application`() {
        val token = localTokenMinter.mintForHuman("nobody@example.com")
        val headers = HttpHeaders().apply { setBearerAuth(token) }

        val response =
            restTemplate.exchange("/api/v1/greeting", HttpMethod.GET, HttpEntity<Void>(headers), String::class.java)

        assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        assertThat(response.headers.contentType?.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue()
        assertThat(response.body).contains("auth.unauthorized")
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
