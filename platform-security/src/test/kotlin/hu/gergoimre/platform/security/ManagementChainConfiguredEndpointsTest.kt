package hu.gergoimre.platform.security

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.postgresql.Driver
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import javax.sql.DataSource

/**
 * Covers `platform.security.management.permitted-endpoints` widening the management
 * chain's allow-list beyond the default: [PlatformSecurityIntegrationTest] already
 * covers the unconfigured default (`health`, `info`, `prometheus`).
 */
@SpringBootTest(
    classes = [ManagementChainConfiguredEndpointsTest.SecurityTestApp::class],
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        "platform.security.edge=local",
        "platform.security.management.permitted-endpoints=health,info,prometheus,env",
        "management.endpoints.web.exposure.include=health,info,prometheus,env,beans",
        // This test sets up its own schema via raw SQL (setUpSchema below), unrelated
        // to the schema-management feature under test elsewhere.
        "platform.security.schema.management=none",
        "platform.web.schema.management=none",
        // Flyway is now on the test classpath (for the schema-management feature
        // itself), which would otherwise auto-activate Boot's own default app-level
        // Flyway against the schema this test set up by hand.
        "spring.flyway.enabled=false",
    ],
)
@Testcontainers
class ManagementChainConfiguredEndpointsTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `an endpoint added to the configured allow-list is permitted with no authentication`() {
        mockMvc.perform(get("/actuator/env")).andExpect(status().isOk)
    }

    @Test
    fun `an exposed endpoint not on the configured allow-list is still denied`() {
        mockMvc.perform(get("/actuator/beans")).andExpect(status().isUnauthorized)
    }

    @Configuration
    @EnableAutoConfiguration
    class SecurityTestApp {
        @Bean
        fun clock(): Clock = Clock.systemUTC()

        @Bean
        fun objectMapper(): JsonMapper = JsonMapper.builder().findAndAddModules().build()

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
            ManagementChainConfiguredEndpointsTest::class.java
                .getResourceAsStream("/platform/security/schema/V1__roles.sql")!!
                .bufferedReader()
                .readText()
                .split(";")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
    }
}
