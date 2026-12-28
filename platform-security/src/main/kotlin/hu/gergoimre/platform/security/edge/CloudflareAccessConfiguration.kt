package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.security.PlatformSecurityProperties
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtClaimValidator
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver

private const val ACCESS_JWT_HEADER = "Cf-Access-Jwt-Assertion"
private const val AUD_CLAIM = "aud"

/**
 * Selected by `platform.security.edge=cloudflare`. A deployed environment that forgets
 * to set this has no [JwtDecoder] bean here, and the API chain refuses to start (it
 * requires a `Converter<Jwt, AbstractAuthenticationToken>` bean with no fallback) —
 * which is the correct outcome; see [hu.gergoimre.platform.security.EdgeConfigurationGuard]
 * for the named-cause version of the same check.
 */
@Configuration
@ConditionalOnProperty(
    prefix = "platform.security",
    name = ["edge"],
    havingValue = PlatformSecurityProperties.EDGE_CLOUDFLARE,
)
class CloudflareAccessConfiguration(
    private val properties: PlatformSecurityProperties,
) {
    /**
     * Access does not use `Authorization: Bearer`. It puts the signed assertion in the
     * [ACCESS_JWT_HEADER] header.
     *
     * HEADER ONLY. Access also sets a `CF_Authorization` cookie for browser
     * navigation, which this application never reads. The Access edge itself, though,
     * validates that cookie and adds the header to every request that carries it,
     * cross-site ones included, so on this edge the API chain runs
     * [hu.gergoimre.platform.security.chain.SameOriginFilter] by default
     * (`platform.security.csrf.same-origin`).
     */
    @Bean
    fun bearerTokenResolver(): BearerTokenResolver =
        BearerTokenResolver { request: HttpServletRequest -> request.getHeader(ACCESS_JWT_HEADER) }

    @Bean
    fun jwtDecoder(): JwtDecoder {
        val teamDomain =
            requireNotNull(properties.access.teamDomain) {
                "platform.security.access.team-domain is required when platform.security.edge=cloudflare"
            }
        val audTag =
            requireNotNull(properties.access.audTag) {
                "platform.security.access.aud-tag is required when platform.security.edge=cloudflare"
            }
        val issuer = "https://$teamDomain"
        val decoder = NimbusJwtDecoder.withJwkSetUri("$issuer/cdn-cgi/access/certs").build()
        val audValidator =
            JwtClaimValidator<List<String>>(AUD_CLAIM) { audTag in it.orEmpty() }
        val validator: OAuth2TokenValidator<Jwt> =
            DelegatingOAuth2TokenValidator(JwtValidators.createDefaultWithIssuer(issuer), audValidator)
        decoder.setJwtValidator(validator)
        return decoder
    }

    @Bean
    fun principalConverter(directory: PrincipalDirectory): Converter<Jwt, AbstractAuthenticationToken> {
        val converter: Converter<Jwt, AbstractAuthenticationToken> = CloudflareAccessPrincipalConverter(directory)
        return converter
    }
}
