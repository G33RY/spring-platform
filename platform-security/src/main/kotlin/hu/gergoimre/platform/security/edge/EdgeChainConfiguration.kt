package hu.gergoimre.platform.security.edge

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt

private typealias JwtConverter = Converter<Jwt, AbstractAuthenticationToken>

/**
 * Bridges whichever edge is selected into the API chain: the [EdgeJwtCustomizer] bean
 * exists only when an edge has contributed its `Converter<Jwt, AbstractAuthenticationToken>`,
 * so with no edge selected there is no customizer and the chain refuses to start.
 */
@Configuration
class EdgeChainConfiguration {
    @Bean
    fun edgeJwtCustomizer(converter: JwtConverter): EdgeJwtCustomizer = EdgeJwtCustomizer(converter)
}
