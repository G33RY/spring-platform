package hu.gergoimre.platform.web.schema

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import javax.sql.DataSource

@Testcontainers
class PlatformWebSchemaInitializerTest {
    private lateinit var dataSource: DataSource
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun resetSchema() {
        dataSource =
            SimpleDriverDataSource(org.postgresql.Driver(), postgres.jdbcUrl, postgres.username, postgres.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        jdbcTemplate.execute("DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
    }

    @Test
    fun `migrate on a fresh schema creates idempotency_keys and the history table`() {
        PlatformWebSchemaInitializer(dataSource, SchemaManagement.MIGRATE)

        assertThat(tableExists("idempotency_keys")).isTrue()
        assertThat(tableExists("platform_web_schema_history")).isTrue()
    }

    @Test
    fun `validate on a fresh schema fails boot naming the property when a migration is pending`() {
        assertThatThrownBy { PlatformWebSchemaInitializer(dataSource, SchemaManagement.VALIDATE) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("platform.web.schema.management")
            .hasMessageContaining("pending")

        assertThat(tableExists("idempotency_keys")).isFalse()
    }

    @Test
    fun `none does nothing to the schema`() {
        PlatformWebSchemaInitializer(dataSource, SchemaManagement.NONE)

        assertThat(tableExists("idempotency_keys")).isFalse()
        assertThat(tableExists("platform_web_schema_history")).isFalse()
    }

    @Test
    fun `baselines at the latest version when idempotency_keys already exists with no history table`() {
        // Simulates a consumer who copied V1__idempotency.sql into their own migrations
        // (the pre-0.3.0 README instruction) before this auto-migration existed.
        jdbcTemplate.execute(
            """
            CREATE TABLE idempotency_keys (
                id uuid PRIMARY KEY,
                idempotency_key text NOT NULL,
                principal_subject text NOT NULL,
                endpoint text NOT NULL,
                request_hash text NOT NULL,
                status text NOT NULL,
                response_status integer,
                response_content_type text,
                response_body bytea,
                response_headers text,
                created_at timestamptz NOT NULL,
                completed_at timestamptz,
                expires_at timestamptz NOT NULL,
                CONSTRAINT uq_idempotency_scope UNIQUE (idempotency_key, principal_subject, endpoint)
            )
            """.trimIndent(),
        )

        PlatformWebSchemaInitializer(dataSource, SchemaManagement.MIGRATE)

        assertThat(tableExists("platform_web_schema_history")).isTrue()
        val appliedVersions =
            jdbcTemplate.queryForList(
                "SELECT version FROM platform_web_schema_history ORDER BY installed_rank",
                String::class.java,
            )
        assertThat(appliedVersions).containsExactly("1")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT type FROM platform_web_schema_history WHERE version = '1'",
                String::class.java,
            ),
        ).isEqualTo("BASELINE")
    }

    private fun tableExists(name: String): Boolean =
        jdbcTemplate.queryForObject("SELECT to_regclass(?) IS NOT NULL", Boolean::class.java, name) ?: false

    private companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
