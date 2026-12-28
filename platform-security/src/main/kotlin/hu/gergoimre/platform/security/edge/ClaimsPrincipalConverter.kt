package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.core.security.AppPrincipal
import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt

/**
 * THE swappable class. Everything about how a verified [Jwt]'s claims map to an
 * [AppPrincipal] lives in [extractPrincipal] — overridden per edge (see
 * [hu.gergoimre.platform.security.edge.CloudflareAccessPrincipalConverter]).
 * Everything token/decoder-specific about an edge lives in that edge's own
 * `@Configuration` class. Nothing downstream of this converter (controllers, policies,
 * services) ever changes when the edge changes.
 *
 * The base implementation reads the standard OIDC `sub` claim as a human identifier —
 * used directly by the generic OIDC edge. [PrincipalDirectory] owns what
 * `sub` actually means for a given deployment (an email, an opaque user id, ...).
 */
open class ClaimsPrincipalConverter(
    private val directory: PrincipalDirectory,
) : Converter<Jwt, AbstractAuthenticationToken> {
    final override fun convert(source: Jwt): AbstractAuthenticationToken {
        val principal =
            extractPrincipal(source, directory)
                ?: throw NotProvisionedException("Authenticated at the edge but not provisioned in this application")
        return AppAuthentication(principal)
    }

    protected open fun extractPrincipal(
        jwt: Jwt,
        directory: PrincipalDirectory,
    ): AppPrincipal? = jwt.subject?.let(directory::findHumanByEmail)
}
