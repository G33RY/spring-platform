package hu.gergoimre.platform.web

import hu.gergoimre.platform.observability.ObservabilityAutoConfiguration
import hu.gergoimre.platform.web.error.FrameworkError
import hu.gergoimre.platform.web.error.ProblemDetailLocalizer
import hu.gergoimre.platform.web.error.Problems
import hu.gergoimre.platform.web.idempotency.IdempotencyKeyFilter
import hu.gergoimre.platform.web.idempotency.IdempotencyKeyPurger
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.util.Locale

private const val PURGE_ENABLED = "platform.web.idempotency.purge.enabled=true"

class PlatformWebAutoConfigurationTest {
    @Configuration(proxyBeanMethods = false)
    class Deps {
        @Bean fun clock(): Clock = Clock.systemUTC()

        @Bean fun objectMapper(): JsonMapper = JsonMapper()

        @Bean fun jdbcTemplate(): JdbcTemplate = JdbcTemplate(SimpleDriverDataSource())

        @Bean fun requestMappingHandlerMapping(): RequestMappingHandlerMapping = RequestMappingHandlerMapping()

        @Bean fun unrelatedFilter(): Filter = Filter { req, resp, chain -> chain.doFilter(req, resp) }
    }

    @Test
    fun `idempotency filter registers alongside other Filter beans including the MDC filter`() {
        WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    ObservabilityAutoConfiguration::class.java,
                    PlatformWebAutoConfiguration::class.java,
                ),
            ).withUserConfiguration(Deps::class.java)
            .run { ctx ->
                assertThat(ctx).hasSingleBean(IdempotencyKeyFilter::class.java)
                assertThat(ctx).hasBean("idempotencyKeyFilter")
                assertThat(ctx).hasBean("requestContextMdcFilter")
                assertThat(ctx.getBeansOfType(Filter::class.java)).hasSizeGreaterThanOrEqualTo(3)
            }
    }

    private val purgeRunner =
        WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    ObservabilityAutoConfiguration::class.java,
                    PlatformWebAutoConfiguration::class.java,
                ),
            ).withUserConfiguration(Deps::class.java)

    @Test
    fun `the idempotency key purger is off unless enabled`() {
        purgeRunner.run { ctx -> assertThat(ctx).doesNotHaveBean(IdempotencyKeyPurger::class.java) }
        purgeRunner
            .withPropertyValues(PURGE_ENABLED, "platform.web.idempotency.purge.interval=1d")
            .run { ctx -> assertThat(ctx).hasSingleBean(IdempotencyKeyPurger::class.java) }
    }

    @Test
    fun `a purge interval of zero refuses to bind`() {
        purgeRunner
            .withPropertyValues(PURGE_ENABLED, "platform.web.idempotency.purge.interval=0s")
            .run { ctx -> assertThat(ctx).hasFailed() }
    }

    @Test
    fun `a project's ProblemDetailLocalizer bean is the one Problems consults`() {
        WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    ObservabilityAutoConfiguration::class.java,
                    PlatformWebAutoConfiguration::class.java,
                ),
            ).withUserConfiguration(Deps::class.java)
            .withBean(ProblemDetailLocalizer::class.java, { ProblemDetailLocalizer { _, _, _ -> "Hiba" } })
            .run { ctx ->
                val problem = ctx.getBean(Problems::class.java).of(FrameworkError.INTERNAL, Locale.ENGLISH)

                assertThat(problem.detail).isEqualTo("Hiba")
            }
    }
}
