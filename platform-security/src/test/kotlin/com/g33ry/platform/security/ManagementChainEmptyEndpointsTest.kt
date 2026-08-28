package com.g33ry.platform.security

import com.fasterxml.jackson.databind.ObjectMapper
import com.g33ry.platform.core.security.AppPrincipal
import com.g33ry.platform.security.edge.PrincipalDirectory
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.postgresql.Driver
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Clock
import javax.sql.DataSource

/**
 * Covers `platform.security.management.permitted-endpoints` configured empty: nothing
 * on the management port is reachable without authentication.
 */
@SpringBootTest(
    classes = [ManagementChainEmptyEndpointsTest.SecurityTestApp::class],
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        // Needed for LocalEdgeConfiguration's @ConditionalOnProperty, which reads the
        // raw environment property - the properties bean override below is what the
        // management chain itself actually reads permitted-endpoints from.
        "platform.security.edge=local",
        "management.endpoints.web.exposure.include=health",
    ],
)
@Testcontainers
class ManagementChainEmptyEndpointsTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `an empty allow-list denies even the default probe endpoints`() {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isUnauthorized)
    }

    @Configuration
    @EnableAutoConfiguration
    class SecurityTestApp {
        // A property-source string of "" for a List<String> constructor-bound property
        // binds back to the constructor's default value, not an empty list, so an empty
        // configured list is exercised here by overriding the properties bean directly.
        @Bean
        @Primary
        fun platformSecurityProperties(): PlatformSecurityProperties =
            PlatformSecurityProperties(
                edge = PlatformSecurityProperties.EDGE_LOCAL,
                management = PlatformSecurityProperties.Management(permittedEndpoints = emptyList()),
            )

        @Bean
        fun clock(): Clock = Clock.systemUTC()

        @Bean
        fun objectMapper(): ObjectMapper = ObjectMapper().findAndRegisterModules()

        @Bean
        fun dataSource(): DataSource =
            SimpleDriverDataSource().apply {
                setDriverClass(Driver::class.java)
                url = postgres.jdbcUrl
                username = postgres.username
                password = postgres.password
            }

        @Bean
        fun jdbcTemplate(dataSource: DataSource): JdbcTemplate = JdbcTemplate(dataSource)

        @Bean
        fun principalDirectory(): PrincipalDirectory =
            object : PrincipalDirectory {
                override fun findHumanByEmail(email: String): AppPrincipal? = null

                override fun findServiceClient(clientId: String): AppPrincipal? = null
            }
    }

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")

        @BeforeAll
        @JvmStatic
        fun setUpSchema() {
            val jdbcTemplate =
                JdbcTemplate(
                    SimpleDriverDataSource().apply {
                        setDriverClass(Driver::class.java)
                        url = postgres.jdbcUrl
                        username = postgres.username
                        password = postgres.password
                    },
                )
            listOf("user_roles", "role_permissions", "roles").forEach {
                jdbcTemplate.execute("DROP TABLE IF EXISTS $it")
            }
            readSchemaDdl().forEach { jdbcTemplate.execute(it) }
        }

        private fun readSchemaDdl(): List<String> =
            ManagementChainEmptyEndpointsTest::class.java
                .getResourceAsStream("/platform/schema/V1__roles.sql")!!
                .bufferedReader()
                .readText()
                .split(";")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
    }
}
