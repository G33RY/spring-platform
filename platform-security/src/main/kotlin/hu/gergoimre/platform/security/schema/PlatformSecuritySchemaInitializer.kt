package hu.gergoimre.platform.security.schema

import org.flywaydb.core.Flyway
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import javax.sql.DataSource

private const val LOCATION = "classpath:platform/security/schema"
private const val HISTORY_TABLE = "platform_security_schema_history"
private const val MANAGEMENT_PROPERTY = "platform.security.schema.management"

// Ordered oldest-to-newest: each migration version mapped to a table it creates, used
// to detect how far a pre-existing (copied-in) schema already got. Append a new entry
// here alongside each new Vn__ migration file.
private val VERSION_TABLES = listOf("1" to "roles")

/**
 * Runs platform-security's own schema (`platform/security/schema/V*.sql`, currently
 * `roles`/`role_permissions`/`user_roles`) through its own Flyway instance and history
 * table ([HISTORY_TABLE]), governed by [MANAGEMENT_PROPERTY]. Creating this bean
 * performs the migration/validation work; its *creation order* relative to
 * [hu.gergoimre.platform.security.authz.JdbcRoleAuthorityReader],
 * [hu.gergoimre.platform.security.authz.PermissionRegistry], and the application's own
 * Flyway is enforced separately by [PlatformSecuritySchemaOrderingPostProcessor].
 *
 * Detects a consumer who copied migration SQL into their own migrations before this
 * auto-migration existed (the pre-0.3.0 README instruction): with no [HISTORY_TABLE],
 * this baselines at the highest version in [VERSION_TABLES] whose table already exists
 * (never merely because the schema is non-empty for some unrelated reason), instead of
 * re-running - and failing on - a `CREATE TABLE` that already ran once under the old
 * copy-in workflow.
 */
class PlatformSecuritySchemaInitializer(
    dataSource: DataSource,
    management: SchemaManagement,
) {
    init {
        if (management != SchemaManagement.NONE) {
            when (management) {
                SchemaManagement.VALIDATE -> validate(buildFlyway(dataSource, baselineVersion = "0"))
                SchemaManagement.MIGRATE -> buildFlyway(dataSource, resolveBaselineVersion(dataSource)).migrate()
                SchemaManagement.NONE -> Unit
            }
        }
    }

    private fun buildFlyway(
        dataSource: DataSource,
        baselineVersion: String,
    ): Flyway =
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(LOCATION)
            .table(HISTORY_TABLE)
            .baselineOnMigrate(true)
            .baselineVersion(baselineVersion)
            .load()

    private fun resolveBaselineVersion(dataSource: DataSource): String {
        if (tableExists(dataSource, HISTORY_TABLE)) return "0"

        val highestApplied = VERSION_TABLES.lastOrNull { (_, table) -> tableExists(dataSource, table) }
        return if (highestApplied == null) {
            "0"
        } else {
            val (version, table) = highestApplied
            log.info(
                "{} already present with no {} history table - baselining at version {} instead of " +
                    "re-running its migrations (this consumer likely copied the SQL into its own " +
                    "migrations before {} existed)",
                table,
                HISTORY_TABLE,
                version,
                MANAGEMENT_PROPERTY,
            )
            version
        }
    }

    private fun tableExists(
        dataSource: DataSource,
        tableName: String,
    ): Boolean =
        JdbcTemplate(dataSource).queryForObject(
            "SELECT to_regclass(?) IS NOT NULL",
            Boolean::class.java,
            tableName,
        ) ?: false

    private fun validate(flyway: Flyway) {
        // Checked explicitly, and BEFORE flyway.validate(), so a pending migration
        // fails with our own message naming the property - Flyway's own validate()
        // already fails on a pending migration by default, but with a message that
        // doesn't mention platform.security.schema.management at all.
        val pending = flyway.info().pending()
        check(pending.isEmpty()) {
            "platform-security schema has ${pending.size} pending migration(s) " +
                "(${pending.joinToString { it.version.toString() }}) - run with " +
                "$MANAGEMENT_PROPERTY=migrate as a migrate-as-job step before starting the application, " +
                "or set $MANAGEMENT_PROPERTY=none to skip this check"
        }
        flyway.validate()
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger(PlatformSecuritySchemaInitializer::class.java)
    }
}
