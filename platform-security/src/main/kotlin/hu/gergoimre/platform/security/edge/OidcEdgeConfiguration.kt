package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.security.PlatformSecurityProperties
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.convert.converter.Converter
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.oauth2.jwt.Jwt

/**
 * Selected by `platform.security.edge=oidc`: any standards-compliant OIDC issuer, the
 * standard `Authorization: Bearer` header, and the standard `sub` claim.
 *
 * The [org.springframework.security.oauth2.jwt.JwtDecoder] is NOT configured here —
 * Spring Boot's own `spring.security.oauth2.resourceserver.jwt.issuer-uri` property
 * (standard Boot autoconfiguration, already on the classpath via
 * spring-boot-starter-oauth2-resource-server) builds it. This edge only adds the piece
 * Boot cannot know: how a verified [Jwt] maps to an [hu.gergoimre.platform.core.security.AppPrincipal].
 */
@Configuration
@ConditionalOnProperty(
    prefix = "platform.security",
    name = ["edge"],
    havingValue = PlatformSecurityProperties.EDGE_OIDC,
)
class OidcEdgeConfiguration {
    @Bean
    fun principalConverter(directory: PrincipalDirectory): Converter<Jwt, AbstractAuthenticationToken> {
        val converter: Converter<Jwt, AbstractAuthenticationToken> = ClaimsPrincipalConverter(directory)
        return converter
    }
}
