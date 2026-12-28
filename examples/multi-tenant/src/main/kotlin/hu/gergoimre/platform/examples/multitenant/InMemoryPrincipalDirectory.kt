package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.springframework.stereotype.Component

/**
 * A hardcoded directory for this example. A real app backs [PrincipalDirectory] with its
 * own user store — this library never looks permissions up itself, so this class is
 * entirely application code. The `tenant` attribute below is likewise this app's own
 * decision; spring-platform never reads or writes it.
 */
@Component
class InMemoryPrincipalDirectory : PrincipalDirectory {
    private val humans =
        mapOf(
            "acme-demo@example.com" to
                AppPrincipal(
                    subject = "acme-demo@example.com",
                    kind = PrincipalKind.HUMAN,
                    authorities = setOf(AppPermission.NOTES_READ.authority),
                    attributes = mapOf("tenant" to "acme"),
                ),
            "globex-demo@example.com" to
                AppPrincipal(
                    subject = "globex-demo@example.com",
                    kind = PrincipalKind.HUMAN,
                    authorities = setOf(AppPermission.NOTES_READ.authority),
                    attributes = mapOf("tenant" to "globex"),
                ),
        )

    override fun findHumanByEmail(email: String): AppPrincipal? = humans[email]

    override fun findServiceClient(clientId: String): AppPrincipal? = null
}
