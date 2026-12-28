package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.core.security.AppPrincipal
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority

/** The [org.springframework.security.core.Authentication] whose principal is always an [AppPrincipal]. */
class AppAuthentication(
    private val appPrincipal: AppPrincipal,
) : AbstractAuthenticationToken(appPrincipal.authorities.map { SimpleGrantedAuthority(it) }) {
    init {
        isAuthenticated = true
    }

    override fun getCredentials(): Any? = null

    override fun getPrincipal(): AppPrincipal = appPrincipal
}
