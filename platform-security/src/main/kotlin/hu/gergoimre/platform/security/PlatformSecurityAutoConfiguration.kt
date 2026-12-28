package hu.gergoimre.platform.security

import hu.gergoimre.platform.security.authz.JdbcRoleAuthorityReader
import hu.gergoimre.platform.security.authz.MethodSecurityConfiguration
import hu.gergoimre.platform.security.authz.PermissionRegistry
import hu.gergoimre.platform.security.authz.PermissionSet
import hu.gergoimre.platform.security.authz.RoleAuthorityReader
import hu.gergoimre.platform.security.chain.SecurityConfiguration
import hu.gergoimre.platform.security.edge.CloudflareAccessConfiguration
import hu.gergoimre.platform.security.edge.CompositeEdgeConfiguration
import hu.gergoimre.platform.security.edge.EdgeChainConfiguration
import hu.gergoimre.platform.security.edge.LocalEdgeConfiguration
import hu.gergoimre.platform.security.edge.OidcEdgeConfiguration
import hu.gergoimre.platform.security.error.ProblemDetailAccessDeniedHandler
import hu.gergoimre.platform.security.error.ProblemDetailAuthEntryPoint
import hu.gergoimre.platform.web.error.Problems
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.web.context.reactive.ReactiveWebApplicationContext
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.json.JsonMapper

/**
 * Auto-configuration for spring-platform's security edge: [MethodSecurityConfiguration],
 * [SecurityConfiguration] (the API + management chains), [EdgeConfigurationGuard],
 * [PermissionRegistry], and the ProblemDetail-rendering entry point / access-denied
 * handler. The four edge configurations ([CloudflareAccessConfiguration],
 * [OidcEdgeConfiguration], [LocalEdgeConfiguration], [CompositeEdgeConfiguration]) are
 * always imported but each is individually `@ConditionalOnProperty`-gated, so only the
 * selected one activates. Every bean is `@ConditionalOnMissingBean`, so a consuming
 * project can override any piece.
 *
 * Everything but method security is the HTTP edge, so it registers only in a servlet
 * web application ([ServletEdge]). A non-web run of the same application (a
 * migrate-only job with `spring.main.web-application-type=none`) needs no edge
 * configured and starts without it; [MethodSecurityConfiguration] stays on in every
 * application type, so a `@HasAuthority` method is still denied to a caller with no
 * authentication there. A reactive (WebFlux) application refuses to start
 * ([servletApplicationGuard]).
 */
@AutoConfiguration
@Import(MethodSecurityConfiguration::class)
@EnableConfigurationProperties(PlatformSecurityProperties::class)
class PlatformSecurityAutoConfiguration {
    /**
     * Refuses to start a reactive (WebFlux) application: the edge is built from servlet
     * filters, so there it would register nothing and leave the application on Spring
     * Boot's own default security instead, with no error.
     */
    @Bean
    fun servletApplicationGuard(context: ApplicationContext): SmartInitializingSingleton =
        SmartInitializingSingleton {
            check(context !is ReactiveWebApplicationContext) {
                "platform-security secures servlet web applications only (Spring MVC), and this is a reactive " +
                    "(WebFlux) application. Use spring-boot-starter-web, or remove platform-security."
            }
        }

    /** The HTTP security edge: filter chains, edges, and the checks that serve them. */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    @Import(
        SecurityConfiguration::class,
        CloudflareAccessConfiguration::class,
        OidcEdgeConfiguration::class,
        LocalEdgeConfiguration::class,
        CompositeEdgeConfiguration::class,
        EdgeChainConfiguration::class,
    )
    internal class ServletEdge {
        @Bean
        @ConditionalOnMissingBean
        fun edgeConfigurationGuard(
            environment: Environment,
            properties: PlatformSecurityProperties,
        ): EdgeConfigurationGuard = EdgeConfigurationGuard(environment, properties)

        @Bean
        @ConditionalOnMissingBean(RoleAuthorityReader::class)
        fun jdbcRoleAuthorityReader(jdbc: JdbcTemplate): RoleAuthorityReader = JdbcRoleAuthorityReader(jdbc)

        @Bean
        @ConditionalOnMissingBean
        fun permissionRegistry(
            sets: List<PermissionSet>,
            roleAuthorityReader: RoleAuthorityReader,
            // Qualified: when Actuator's @ControllerEndpoint support is on the classpath it
            // registers its own second RequestMappingHandlerMapping bean
            // ("controllerEndpointHandlerMapping"), which would otherwise make this
            // injection point ambiguous.
            @Qualifier("requestMappingHandlerMapping") handlerMapping: RequestMappingHandlerMapping,
        ): PermissionRegistry = PermissionRegistry(sets, roleAuthorityReader, handlerMapping)

        @Bean
        @ConditionalOnMissingBean
        fun problemDetailAuthEntryPoint(
            problems: Problems,
            objectMapper: JsonMapper,
        ): AuthenticationEntryPoint = ProblemDetailAuthEntryPoint(problems, objectMapper)

        @Bean
        @ConditionalOnMissingBean
        fun problemDetailAccessDeniedHandler(
            problems: Problems,
            objectMapper: JsonMapper,
        ): AccessDeniedHandler = ProblemDetailAccessDeniedHandler(problems, objectMapper)
    }
}
