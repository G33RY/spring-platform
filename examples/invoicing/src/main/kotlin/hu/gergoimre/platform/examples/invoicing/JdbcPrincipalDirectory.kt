package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component

/**
 * Turns a verified caller into an [AppPrincipal] with the authorities of its roles, read
 * from platform-security's own `user_roles` and `role_permissions` tables. A caller with no
 * role is unknown: returning `null` makes the library answer 401.
 */
@Component
class JdbcPrincipalDirectory(
    private val jdbc: JdbcTemplate,
) : PrincipalDirectory {
    override fun findHumanByEmail(email: String): AppPrincipal? = principal(email, PrincipalKind.HUMAN)

    override fun findServiceClient(clientId: String): AppPrincipal? = principal(clientId, PrincipalKind.SERVICE)

    private fun principal(
        subject: String,
        kind: PrincipalKind,
    ): AppPrincipal? {
        val authorities =
            jdbc
                .queryForList(
                    """
                    SELECT DISTINCT rp.authority
                    FROM user_roles ur
                    JOIN role_permissions rp ON rp.role_name = ur.role_name
                    WHERE ur.subject = ?
                    """.trimIndent(),
                    String::class.java,
                    subject,
                ).filterNotNull()
                .toSet()
        return if (authorities.isEmpty()) null else AppPrincipal(subject = subject, kind = kind, authorities = authorities)
    }
}
