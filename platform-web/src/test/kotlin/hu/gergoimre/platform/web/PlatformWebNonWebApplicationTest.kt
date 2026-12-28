package hu.gergoimre.platform.web

import hu.gergoimre.platform.web.error.Problems
import hu.gergoimre.platform.web.idempotency.IdempotencyKeyFilter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import javax.sql.DataSource

/**
 * A migrate-only run (`spring.main.web-application-type=none`, see docs/operations.md):
 * the application has a `DataSource`, so a `JdbcTemplate`, but no servlet context and
 * so no Spring MVC handler mapping for the `Idempotency-Key` filter to read.
 */
class PlatformWebNonWebApplicationTest {
    @Test
    fun `a non-web application with a database starts without the Idempotency-Key filter`() {
        ApplicationContextRunner()
            .withBean(Clock::class.java, { Clock.systemUTC() })
            .withBean(JsonMapper::class.java, { JsonMapper() })
            .withBean(DataSource::class.java, { mock(DataSource::class.java) })
            .withConfiguration(
                AutoConfigurations.of(
                    JdbcTemplateAutoConfiguration::class.java,
                    PlatformWebAutoConfiguration::class.java,
                ),
            ).run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(IdempotencyKeyFilter::class.java)
                assertThat(context).hasSingleBean(Problems::class.java)
            }
    }
}
