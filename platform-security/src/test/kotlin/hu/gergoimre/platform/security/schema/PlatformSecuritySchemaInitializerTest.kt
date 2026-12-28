package hu.gergoimre.platform.security.schema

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
class PlatformSecuritySchemaInitializerTest {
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
    fun `migrate on a fresh schema creates roles and the history table`() {
        PlatformSecuritySchemaInitializer(dataSource, SchemaManagement.MIGRATE)

        assertThat(tableExists("roles")).isTrue()
        assertThat(tableExists("role_permissions")).isTrue()
        assertThat(tableExists("user_roles")).isTrue()
        assertThat(tableExists("platform_security_schema_history")).isTrue()
    }

    @Test
    fun `validate on a fresh schema fails boot naming the property when a migration is pending`() {
        assertThatThrownBy { PlatformSecuritySchemaInitializer(dataSource, SchemaManagement.VALIDATE) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("platform.security.schema.management")
            .hasMessageContaining("pending")

        assertThat(tableExists("roles")).isFalse()
    }

    @Test
    fun `none does nothing to the schema`() {
        PlatformSecuritySchemaInitializer(dataSource, SchemaManagement.NONE)

        assertThat(tableExists("roles")).isFalse()
        assertThat(tableExists("platform_security_schema_history")).isFalse()
    }

    @Test
    fun `baselines at the latest version when roles already exists with no history table`() {
        // Simulates a consumer who copied V1__roles.sql into their own migrations
        // (the pre-0.3.0 README instruction) before this auto-migration existed.
        jdbcTemplate.execute(
            """
            CREATE TABLE roles (
                name text PRIMARY KEY,
                description text NOT NULL,
                system boolean NOT NULL DEFAULT false
            )
            """.trimIndent(),
        )
        jdbcTemplate.execute(
            """
            CREATE TABLE role_permissions (
                role_name text NOT NULL REFERENCES roles (name) ON DELETE CASCADE,
                authority text NOT NULL,
                PRIMARY KEY (role_name, authority)
            )
            """.trimIndent(),
        )
        jdbcTemplate.execute(
            """
            CREATE TABLE user_roles (
                subject text NOT NULL,
                role_name text NOT NULL REFERENCES roles (name),
                PRIMARY KEY (subject, role_name)
            )
            """.trimIndent(),
        )

        PlatformSecuritySchemaInitializer(dataSource, SchemaManagement.MIGRATE)

        assertThat(tableExists("platform_security_schema_history")).isTrue()
        val appliedVersions =
            jdbcTemplate.queryForList(
                "SELECT version FROM platform_security_schema_history ORDER BY installed_rank",
                String::class.java,
            )
        assertThat(appliedVersions).containsExactly("1")
        assertThat(
            jdbcTemplate.queryForObject(
                "SELECT type FROM platform_security_schema_history WHERE version = '1'",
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
