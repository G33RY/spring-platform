package hu.gergoimre.platform.observability.logging

import jakarta.servlet.http.HttpServletRequest

/**
 * Contributes extra MDC keys for [RequestContextMdcFilter] to stamp onto every log line
 * for the duration of a request. Register one (or several — every bean in the context is
 * applied) to add deployment-specific correlation keys; the library's own default,
 * [PrincipalRequestContextContributor], adds `principal.subject` only.
 *
 * This is the seam a multi-tenant project uses to add a `tenant` key — see `docs/tenancy.md` —
 * without this library ever knowing tenants exist.
 */
fun interface RequestContextContributor {
    /** Returns the MDC entries to add for [request]. An empty map contributes nothing. */
    fun contribute(request: HttpServletRequest): Map<String, String>
}
