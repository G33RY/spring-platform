package hu.gergoimre.platform.security.edge

import org.springframework.security.core.AuthenticationException

/**
 * Thrown by [ClaimsPrincipalConverter] when a caller is authenticated at the edge (a
 * valid, verified token) but [PrincipalDirectory] has no [hu.gergoimre.platform.core.security.AppPrincipal]
 * for them. Runs inside the security filter, before any controller — rendered as a
 * `401` by [hu.gergoimre.platform.security.error.ProblemDetailAuthEntryPoint], the same as
 * any other [AuthenticationException].
 */
class NotProvisionedException(
    message: String,
) : AuthenticationException(message) {
    val code = "auth.not_provisioned"
}
