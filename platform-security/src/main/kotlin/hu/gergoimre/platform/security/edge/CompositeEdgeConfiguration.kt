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
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver

private const val ACCESS_JWT_HEADER = "Cf-Access-Jwt-Assertion"
private const val GOOGLE_CERTS_URI = "https://www.googleapis.com/oauth2/v3/certs"
private const val ISS_CLAIM = "iss"
private const val AUD_CLAIM = "aud"
private val GOOGLE_ISSUERS = setOf("https://accounts.google.com", "accounts.google.com")

/**
 * Selected by `platform.security.edge=composite`: a Cloudflare Access assertion when the
 * [ACCESS_JWT_HEADER] header is present, else a Google-issued identity token on the
 * standard bearer header. Both resolve through [CloudflareAccessPrincipalConverter] -
 * same claim shape (`email` for a human), same [PrincipalDirectory] entry, because
 * `email` is the identity key this edge treats as authoritative across both paths. See
 * docs/guides/authentication.md for why this edge exists (a Capacitor mobile app cannot
 * carry an Access cookie/header, but a deployment only has one edge).
 *
 * `platform.security.access.*` is optional here (unlike the `cloudflare` edge): a
 * deployment with no Cloudflare Access in front of it (Google tokens only) leaves
 * `team-domain` unset. `google.audiences` is always required.
 */
@Configuration
@ConditionalOnProperty(
    prefix = "platform.security",
    name = ["edge"],
    havingValue = PlatformSecurityProperties.EDGE_COMPOSITE,
)
class CompositeEdgeConfiguration(
    private val properties: PlatformSecurityProperties,
) {
    @Bean
    fun bearerTokenResolver(): BearerTokenResolver {
        val standardResolver = DefaultBearerTokenResolver()
        return BearerTokenResolver { request: HttpServletRequest ->
            request.getHeader(ACCESS_JWT_HEADER) ?: standardResolver.resolve(request)
        }
    }

    /**
     * When `access.team-domain` is unset, no Cloudflare issuer is registered at all - an
     * incoming [ACCESS_JWT_HEADER] then routes to no decoder and is rejected as an
     * unrecognized issuer ([CompositeJwtDecoder]), never trusted unvalidated. Reuses
     * [CloudflareAccessConfiguration]'s own decoder wholesale (same JWKS, same
     * issuer/audience validation) when Access is configured, rather than re-implementing
     * it.
     */
    @Bean
    fun jwtDecoder(): JwtDecoder {
        val googleDecoder = googleJwtDecoder(properties.google.audiences)
        val decodersByIssuer = GOOGLE_ISSUERS.associateWith { googleDecoder }

        val teamDomain = properties.access.teamDomain ?: return CompositeJwtDecoder(decodersByIssuer)
        requireNotNull(properties.access.audTag) {
            "platform.security.access.aud-tag is required when platform.security.access.team-domain is set"
        }
        val cloudflareDecoder = CloudflareAccessConfiguration(properties).jwtDecoder()
        val cloudflareIssuer = "https://$teamDomain"
        return CompositeJwtDecoder(decodersByIssuer + (cloudflareIssuer to cloudflareDecoder))
    }

    @Bean
    fun principalConverter(directory: PrincipalDirectory): Converter<Jwt, AbstractAuthenticationToken> =
        CloudflareAccessPrincipalConverter(directory)
}

private fun googleJwtDecoder(audiences: List<String>): JwtDecoder {
    require(audiences.isNotEmpty()) {
        "platform.security.google.audiences must be non-empty when platform.security.edge=composite"
    }
    val decoder = NimbusJwtDecoder.withJwkSetUri(GOOGLE_CERTS_URI).build()
    decoder.setJwtValidator(googleIdentityValidator(audiences.toSet()))
    return decoder
}

/** Google's discovery document accepts either issuer form; both are checked. */
internal fun googleIdentityValidator(audiences: Set<String>): OAuth2TokenValidator<Jwt> {
    val issuerValidator = JwtClaimValidator<String>(ISS_CLAIM) { it in GOOGLE_ISSUERS }
    val audienceValidator = JwtClaimValidator<List<String>>(AUD_CLAIM) { aud -> aud.orEmpty().any { it in audiences } }
    return DelegatingOAuth2TokenValidator(JwtValidators.createDefault(), issuerValidator, audienceValidator)
}
