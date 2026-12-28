package hu.gergoimre.platform.security.edge

import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.config.Customizer
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configurers.oauth2.server.resource.OAuth2ResourceServerConfigurer
import org.springframework.security.oauth2.jwt.Jwt

/**
 * The one seam through which the filter chain learns about JWTs. The chain
 * (`hu.gergoimre.platform.security.chain`) never names a `Jwt` type itself — it applies
 * this customizer to the resource-server configurer and lets the selected edge's
 * [ClaimsPrincipalConverter] do the rest — which is what keeps the library passing its
 * own `PlatformSecurityArchRules.jwtStaysAtTheEdge` rule.
 */
class EdgeJwtCustomizer(
    private val converter: Converter<Jwt, AbstractAuthenticationToken>,
) : Customizer<OAuth2ResourceServerConfigurer<HttpSecurity>.JwtConfigurer> {
    override fun customize(jwt: OAuth2ResourceServerConfigurer<HttpSecurity>.JwtConfigurer) {
        jwt.jwtAuthenticationConverter(converter)
    }
}
