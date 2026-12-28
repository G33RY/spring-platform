package hu.gergoimre.platform.security.edge

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.DependsOn
import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt

private typealias JwtConverter = Converter<Jwt, AbstractAuthenticationToken>

/**
 * Bridges whichever edge is selected into the API chain: the [EdgeJwtCustomizer] bean
 * exists only when an edge has contributed its `Converter<Jwt, AbstractAuthenticationToken>`,
 * so with no edge selected there is no customizer and the chain refuses to start.
 * It is created after [hu.gergoimre.platform.security.EdgeConfigurationGuard], so a
 * misconfigured edge fails with the guard's message naming the property, not with a
 * missing-bean error.
 */
@Configuration
class EdgeChainConfiguration {
    @Bean
    @DependsOn("edgeConfigurationGuard")
    fun edgeJwtCustomizer(converter: JwtConverter): EdgeJwtCustomizer = EdgeJwtCustomizer(converter)
}
