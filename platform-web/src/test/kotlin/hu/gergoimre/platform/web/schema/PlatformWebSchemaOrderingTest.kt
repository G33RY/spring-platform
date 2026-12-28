package hu.gergoimre.platform.web.schema

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import javax.sql.DataSource

/**
 * Proves the ordering half of the design: platform-web's own schema migration
 * ([PlatformWebSchemaAutoConfiguration]) completes before the application's own Flyway
 * (`flywayInitializer`) - enforced by [PlatformWebSchemaOrderingPostProcessor] adding
 * `dependsOn` - by pointing the application's Flyway at a migration that references
 * `idempotency_keys`. If platform-web's schema ran second, this application migration
 * would fail with "relation idempotency_keys does not exist".
 */
@Testcontainers
class PlatformWebSchemaOrderingTest {
    @Test
    fun `the application's own Flyway runs after platform-web's schema migration`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.datasource.url=${postgres.jdbcUrl}",
                "spring.datasource.username=${postgres.username}",
                "spring.datasource.password=${postgres.password}",
                "spring.flyway.locations=classpath:db/test-app-migration",
                // The application's own Flyway instance has its own history table, so
                // from ITS perspective the schema is non-empty (platform-web's tables)
                // with no history row yet - the same baseline-on-migrate a real
                // consumer combining app and library migrations in one schema needs.
                "spring.flyway.baseline-on-migrate=true",
                "platform.web.schema.management=migrate",
            ).withConfiguration(
                AutoConfigurations.of(
                    DataSourceAutoConfiguration::class.java,
                    JdbcTemplateAutoConfiguration::class.java,
                    PlatformWebSchemaAutoConfiguration::class.java,
                    FlywayAutoConfiguration::class.java,
                ),
            ).run { context: AssertableApplicationContext ->
                assertThat(context).hasNotFailed()
                assertThat(context).hasBean("platformWebSchemaInitializer")
                assertThat(context).hasBean("flywayInitializer")

                val jdbcTemplate = JdbcTemplate(context.getBean(DataSource::class.java))
                val appThingExists =
                    jdbcTemplate.queryForObject("SELECT to_regclass('app_thing') IS NOT NULL", Boolean::class.java)
                        ?: false
                assertThat(appThingExists).isTrue()
            }
    }

    private companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
