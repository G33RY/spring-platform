package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.core.security.AppPrincipal

/**
 * Looks up a verified caller's [AppPrincipal] — implemented by the consuming project,
 * backed by however it stores users/service accounts and their authorities. This
 * library never looks permissions up itself; it only calls this interface with a
 * verified claim and renders whatever [AppPrincipal] comes back (or a `401` if null).
 */
interface PrincipalDirectory {
    /** A human caller, identified by email. Null if authenticated at the edge but not provisioned here. */
    fun findHumanByEmail(email: String): AppPrincipal?

    /** A service/machine caller, identified by a client id. Null if authenticated but not provisioned here. */
    fun findServiceClient(clientId: String): AppPrincipal?
}
