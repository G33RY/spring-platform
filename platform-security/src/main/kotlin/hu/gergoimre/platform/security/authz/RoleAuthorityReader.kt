package hu.gergoimre.platform.security.authz

import org.springframework.jdbc.core.JdbcTemplate

/** Reads every authority currently referenced by the `role_permissions` table (see `V1__roles.sql`). */
fun interface RoleAuthorityReader {
    fun allGrantedAuthorities(): Set<String>
}

/** The default [RoleAuthorityReader], reading `role_permissions` directly via JDBC. */
class JdbcRoleAuthorityReader(
    private val jdbcTemplate: JdbcTemplate,
) : RoleAuthorityReader {
    override fun allGrantedAuthorities(): Set<String> =
        jdbcTemplate
            .queryForList("SELECT DISTINCT authority FROM role_permissions", String::class.java)
            .filterNotNull()
            .toSet()
}
