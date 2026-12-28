package hu.gergoimre.platform.security

import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.security.authz.PermissionRegistry
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.WebApplicationType
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException
import org.springframework.security.web.SecurityFilterChain
import java.time.Clock
import javax.sql.DataSource

/** A service method guarded the same way an endpoint would be. */
open class GuardedService {
    @HasAuthority("test:read")
    open fun read(): String = "read"
}

/**
 * A migrate-only run (`spring.main.web-application-type=none`, see docs/operations.md)
 * of an application that also serves the API: it has a `DataSource` and the edge
 * configured for its web run, but no servlet context.
 */
@Configuration
@EnableAutoConfiguration
class NonWebTestApp {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun dataSource(): DataSource = mock(DataSource::class.java)

    @Bean
    fun principalDirectory(): PrincipalDirectory = FakePrincipalDirectory()

    @Bean
    fun guardedService(): GuardedService = GuardedService()
}

private val MIGRATE_ONLY_PROPERTIES =
    arrayOf(
        "spring.autoconfigure.exclude=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "spring.flyway.enabled=false",
        "platform.web.schema.management=none",
        "platform.security.schema.management=none",
    )

class PlatformSecurityNonWebApplicationTest {
    private fun runWithoutWebServer(vararg properties: String): ConfigurableApplicationContext =
        SpringApplicationBuilder(NonWebTestApp::class.java)
            .web(WebApplicationType.NONE)
            .properties(*MIGRATE_ONLY_PROPERTIES, *properties)
            .run()

    @Test
    fun `a non-web run of an application configured for the cloudflare edge starts without the HTTP security edge`() {
        runWithoutWebServer(
            "platform.security.edge=cloudflare",
            "platform.security.access.team-domain=example.cloudflareaccess.com",
            "platform.security.access.aud-tag=test-aud",
        ).use { context ->
            assertThat(context.getBeansOfType(SecurityFilterChain::class.java)).isEmpty()
            assertThat(context.getBeansOfType(PermissionRegistry::class.java)).isEmpty()
        }
    }

    @Test
    fun `a non-web run needs no platform security edge configured`() {
        runWithoutWebServer().use { context ->
            assertThat(context.getBeansOfType(EdgeConfigurationGuard::class.java)).isEmpty()
        }
    }

    @Test
    fun `a non-web run still denies a HasAuthority method to a caller with no authentication`() {
        runWithoutWebServer().use { context ->
            val service = context.getBean(GuardedService::class.java)

            assertThatThrownBy { service.read() }.isInstanceOf(AuthenticationCredentialsNotFoundException::class.java)
        }
    }
}
