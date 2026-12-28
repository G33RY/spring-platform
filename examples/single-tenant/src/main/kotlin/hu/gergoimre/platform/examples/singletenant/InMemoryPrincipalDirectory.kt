package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.springframework.stereotype.Component

/**
 * A hardcoded directory for this example. A real app backs [PrincipalDirectory] with its
 * own user store — this library never looks permissions up itself, so this class is
 * entirely application code, no different in kind from what a production app writes.
 */
@Component
class InMemoryPrincipalDirectory : PrincipalDirectory {
    private val humans =
        mapOf(
            "demo@example.com" to
                AppPrincipal(
                    subject = "demo@example.com",
                    kind = PrincipalKind.HUMAN,
                    authorities =
                        setOf(
                            AppPermission.GREETING_READ.authority,
                            AppPermission.ORDERS_CHARGE.authority,
                            AppPermission.SETTINGS_MANAGE.authority,
                        ),
                ),
        )

    private val services =
        mapOf(
            "reporting-service" to
                AppPrincipal(
                    subject = "reporting-service",
                    kind = PrincipalKind.SERVICE,
                    authorities = setOf(AppPermission.GREETING_READ.authority),
                ),
        )

    override fun findHumanByEmail(email: String): AppPrincipal? = humans[email]

    override fun findServiceClient(clientId: String): AppPrincipal? = services[clientId]
}
