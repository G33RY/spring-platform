package hu.gergoimre.platform.web.schema

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import javax.sql.DataSource

/**
 * Why an application whose own migrations start at `V1` needs
 * `spring.flyway.baseline-version: 0` next to `baseline-on-migrate` (see
 * docs/guides/schema-migrations.md): on a fresh database platform-web's tables exist
 * before the application's Flyway runs, so that Flyway baselines, and a baseline marks
 * every version up to `baseline-version` (default `1`) as already applied.
 */
@Testcontainers
class PlatformWebSchemaBaselineTest {
    @BeforeEach
    fun freshDatabase() {
        val dataSource =
            SimpleDriverDataSource(org.postgresql.Driver(), postgres.jdbcUrl, postgres.username, postgres.password)
        JdbcTemplate(dataSource).execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public")
    }

    private fun runner(vararg flywayProperties: String) =
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.datasource.url=${postgres.jdbcUrl}",
                "spring.datasource.username=${postgres.username}",
                "spring.datasource.password=${postgres.password}",
                "spring.flyway.locations=classpath:db/test-app-migration-v1",
                "spring.flyway.baseline-on-migrate=true",
                "platform.web.schema.management=migrate",
                *flywayProperties,
            ).withConfiguration(
                AutoConfigurations.of(
                    DataSourceAutoConfiguration::class.java,
                    JdbcTemplateAutoConfiguration::class.java,
                    PlatformWebSchemaAutoConfiguration::class.java,
                    FlywayAutoConfiguration::class.java,
                ),
            )

    private fun appFirstExists(dataSource: DataSource): Boolean =
        JdbcTemplate(dataSource).queryForObject("SELECT to_regclass('app_first') IS NOT NULL", Boolean::class.java)
            ?: false

    private fun historyTypes(dataSource: DataSource): List<String> =
        JdbcTemplate(dataSource)
            .queryForList("SELECT type FROM flyway_schema_history ORDER BY installed_rank", String::class.java)
            .filterNotNull()

    @Test
    fun `with the default baseline version the application's V1 is silently skipped`() {
        runner().run { context ->
            assertThat(context).hasNotFailed()
            val dataSource = context.getBean(DataSource::class.java)
            assertThat(appFirstExists(dataSource)).isFalse()
            assertThat(historyTypes(dataSource)).containsExactly("BASELINE")
        }
    }

    @Test
    fun `with baseline version 0 the application's V1 is applied`() {
        runner("spring.flyway.baseline-version=0").run { context ->
            assertThat(context).hasNotFailed()
            val dataSource = context.getBean(DataSource::class.java)
            assertThat(appFirstExists(dataSource)).isTrue()
            assertThat(historyTypes(dataSource)).containsExactly("BASELINE", "SQL")
        }
    }

    private companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
