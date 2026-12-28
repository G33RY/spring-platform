package hu.gergoimre.platform.security.edge

import com.nimbusds.jose.jwk.RSAKey
import hu.gergoimre.platform.security.PlatformSecurityProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.convert.converter.Converter
import org.springframework.core.io.ClassPathResource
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
import java.time.Clock

private const val DEV_JWK_PATH = "platform/security/dev/local-edge.jwk.json"
private const val AUD_CLAIM = "aud"

/**
 * Selected by `platform.security.edge=local`, and only then: [hu.gergoimre.platform.security.EdgeConfigurationGuard]
 * refuses to boot if this edge is selected outside the `local`/`test` profile — the
 * committed dev key must never be reachable in a real deployment. `@Profile` here is a
 * second, independent layer (the bean simply does not exist outside those profiles),
 * not the only one.
 *
 * There is no Cloudflare (or any real identity provider) in front of a laptop or a
 * test. This is not a workaround bolted on separately — it is the same seam
 * ([ClaimsPrincipalConverter], the same [BearerTokenResolver] shape, the same filter
 * chain) exercised with real, signed JWTs from a committed, worthless dev key instead
 * of a real IdP. Every line downstream of the decoder runs identically to production.
 */
@Configuration
@Profile("local | test")
@ConditionalOnProperty(
    prefix = "platform.security",
    name = ["edge"],
    havingValue = PlatformSecurityProperties.EDGE_LOCAL,
)
class LocalEdgeConfiguration(
    private val clock: Clock,
    private val properties: PlatformSecurityProperties,
) {
    private val jwk: RSAKey = RSAKey.parse(ClassPathResource(DEV_JWK_PATH).inputStream.bufferedReader().readText())

    /**
     * Same shape as [CloudflareAccessConfiguration.jwtDecoder]: issuer, expiry,
     * audience — a different, committed dev key.
     */
    @Bean
    fun jwtDecoder(): JwtDecoder {
        val decoder = NimbusJwtDecoder.withPublicKey(jwk.toRSAPublicKey()).build()
        val audience = properties.local.audience
        val audValidator = JwtClaimValidator<List<String>>(AUD_CLAIM) { audience in it.orEmpty() }
        val issuerValidator = JwtValidators.createDefaultWithIssuer(properties.local.issuer)
        val validator: OAuth2TokenValidator<Jwt> = DelegatingOAuth2TokenValidator(issuerValidator, audValidator)
        decoder.setJwtValidator(validator)
        return decoder
    }

    /** Standard bearer header locally; the Cloudflare-specific resolver is not active. */
    @Bean
    fun bearerTokenResolver(): BearerTokenResolver = DefaultBearerTokenResolver()

    /**
     * The Cloudflare claim shape, because that is what [LocalTokenMinter] mints:
     * `email` for a human, empty `sub` + `common_name` for a service client. Both
     * caller kinds therefore resolve through [PrincipalDirectory] locally exactly as
     * they do behind Access.
     */
    @Bean
    fun principalConverter(directory: PrincipalDirectory): Converter<Jwt, AbstractAuthenticationToken> {
        val converter: Converter<Jwt, AbstractAuthenticationToken> = CloudflareAccessPrincipalConverter(directory)
        return converter
    }

    @Bean
    fun localTokenMinter(): LocalTokenMinter {
        val local = properties.local
        return LocalTokenMinter(jwk, clock, local.issuer, local.audience)
    }
}
