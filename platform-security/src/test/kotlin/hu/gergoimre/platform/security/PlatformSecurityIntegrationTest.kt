package hu.gergoimre.platform.security

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.Permission
import hu.gergoimre.platform.core.security.PrincipalKind
import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.security.authz.PermissionSet
import hu.gergoimre.platform.security.edge.LocalTokenMinter
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.postgresql.Driver
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import javax.sql.DataSource

private enum class TestPermission(
    override val authority: String,
) : Permission {
    READ("test:read"),
}

@RestController
class ProtectedTestController {
    @GetMapping("/api/protected")
    @HasAuthority("test:read")
    @Suppress("FunctionOnlyReturningConstant") // fixed response body: only the status code is asserted on
    fun read(): String = "granted"

    /** Still requires authentication (default-deny) - just no specific authority. */
    @GetMapping("/api/open")
    @Suppress("FunctionOnlyReturningConstant") // fixed response body: only the status code is asserted on
    fun open(): String = "authenticated"
}

class FakePrincipalDirectory : PrincipalDirectory {
    override fun findHumanByEmail(email: String): AppPrincipal? =
        when (email) {
            "reader@example.com" -> {
                AppPrincipal(subject = email, kind = PrincipalKind.HUMAN, authorities = setOf("test:read"))
            }

            "nobody-in-particular@example.com" -> {
                AppPrincipal(subject = email, kind = PrincipalKind.HUMAN)
            }

            else -> {
                null
            }
        }

    override fun findServiceClient(clientId: String): AppPrincipal? = null
}

/**
 * Covers, against a real filter chain: the API chain rejects an unauthenticated
 * request and grants/denies per `@HasAuthority`, and the management chain permits only
 * the explicitly allowed probe endpoints, denying everything else on that surface too.
 */
@SpringBootTest(
    classes = [PlatformSecurityIntegrationTest.SecurityTestApp::class],
    webEnvironment = SpringBootTest.WebEnvironment.MOCK,
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        "platform.security.edge=local",
        "management.endpoints.web.exposure.include=health,info,env",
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
class PlatformSecurityIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var localTokenMinter: LocalTokenMinter

    @Test
    fun `a request with no token is rejected`() {
        mockMvc.perform(get("/api/open")).andExpect(status().isUnauthorized)
    }

    @Test
    fun `a 401 challenges for a bearer token the same way with no token and with a bad one`() {
        mockMvc
            .perform(get("/api/open"))
            .andExpect(status().isUnauthorized)
            .andExpect(header().stringValues(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
        mockMvc
            .perform(get("/api/open").header(HttpHeaders.AUTHORIZATION, "Bearer not-a-jwt"))
            .andExpect(status().isUnauthorized)
            .andExpect(header().stringValues(HttpHeaders.WWW_AUTHENTICATE, "Bearer"))
    }

    @Test
    fun `a request with a valid token but the wrong authority is denied`() {
        val token = localTokenMinter.mintForHuman("nobody-in-particular@example.com")

        mockMvc
            .perform(get("/api/protected").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isForbidden)
    }

    @Test
    fun `a request with a valid token and the required authority is granted`() {
        val token = localTokenMinter.mintForHuman("reader@example.com")

        mockMvc
            .perform(get("/api/protected").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isOk)
    }

    @Test
    fun `a request with a valid token but no specific authority still passes the default-deny minimum`() {
        val token = localTokenMinter.mintForHuman("nobody-in-particular@example.com")

        mockMvc
            .perform(get("/api/open").header(HttpHeaders.AUTHORIZATION, "Bearer $token"))
            .andExpect(status().isOk)
    }

    @Test
    fun `the management chain permits an explicitly allowed probe with no authentication`() {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk)
    }

    @Test
    fun `the management chain denies an exposed endpoint not on the allow-list`() {
        mockMvc
            .perform(get("/actuator/env"))
            .andExpect(status().isUnauthorized)
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(content().string(containsString("auth.unauthorized")))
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
        fun principalDirectory(): PrincipalDirectory = FakePrincipalDirectory()

        @Bean
        fun testPermissions(): PermissionSet = PermissionSet(TestPermission.entries)

        @Bean
        fun protectedTestController(): ProtectedTestController = ProtectedTestController()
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
            PlatformSecurityIntegrationTest::class.java
                .getResourceAsStream("/platform/security/schema/V1__roles.sql")!!
                .bufferedReader()
                .readText()
                .split(";")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
    }
}
