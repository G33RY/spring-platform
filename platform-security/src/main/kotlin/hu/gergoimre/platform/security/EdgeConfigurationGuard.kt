package hu.gergoimre.platform.security

import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.core.env.Environment

private val KNOWN_EDGES =
    setOf(
        PlatformSecurityProperties.EDGE_CLOUDFLARE,
        PlatformSecurityProperties.EDGE_OIDC,
        PlatformSecurityProperties.EDGE_LOCAL,
        PlatformSecurityProperties.EDGE_COMPOSITE,
    )
private val DEV_PROFILES = setOf("local", "test")
private const val OIDC_AUDIENCES = "spring.security.oauth2.resourceserver.jwt.audiences"

/**
 * Refuses to boot with a clear, named cause if `platform.security.edge` is missing,
 * unrecognized, set to `local` outside the `local`/`test` profile, or set to `oidc`
 * without a token audience. Without one, Spring Boot's OIDC decoder accepts a token the
 * same identity provider issued to any other application. Not gated by any
 * profile or condition itself — it must run in EVERY profile to catch a misconfigured
 * production deployment (e.g. `edge=local` left set after a copy-pasted local config).
 *
 * This is deliberately in addition to, not instead of, the structural guarantee: the
 * API chain requires a `Converter<Jwt, AbstractAuthenticationToken>` bean with no
 * fallback, so an unselected edge fails to boot either way — this class exists only to
 * make that failure's cause immediately obvious instead of a generic
 * `NoSuchBeanDefinitionException`.
 */
class EdgeConfigurationGuard(
    environment: Environment,
    properties: PlatformSecurityProperties,
) {
    init {
        val edge = properties.edge
        checkNotNull(edge) { "platform.security.edge must be set to one of: $KNOWN_EDGES" }
        check(edge in KNOWN_EDGES) {
            "platform.security.edge=\"$edge\" is not recognized - must be one of: $KNOWN_EDGES"
        }

        if (edge == PlatformSecurityProperties.EDGE_LOCAL) {
            val activeProfiles = environment.activeProfiles.toSet()
            check(DEV_PROFILES.any { it in activeProfiles }) {
                "platform.security.edge=local is only permitted with the 'local' or 'test' profile active " +
                    "- refusing to boot with active profiles $activeProfiles"
            }
        }

        if (edge == PlatformSecurityProperties.EDGE_OIDC) {
            val audiences =
                Binder
                    .get(environment)
                    .bind(OIDC_AUDIENCES, Bindable.listOf(String::class.java))
                    .orElse(emptyList())
                    .orEmpty()
            check(audiences.any { it.isNotBlank() }) {
                "platform.security.edge=oidc requires $OIDC_AUDIENCES: the audience (aud) your identity " +
                    "provider puts in tokens for this API. Without it, a token issued to any other " +
                    "application of the same provider is accepted"
            }
        }
    }
}
