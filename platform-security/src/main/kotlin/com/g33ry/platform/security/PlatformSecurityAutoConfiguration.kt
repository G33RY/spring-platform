package com.g33ry.platform.security

import com.g33ry.platform.security.authz.JdbcRoleAuthorityReader
import com.g33ry.platform.security.authz.MethodSecurityConfiguration
import com.g33ry.platform.security.authz.PermissionRegistry
import com.g33ry.platform.security.authz.PermissionSet
import com.g33ry.platform.security.authz.RoleAuthorityReader
import com.g33ry.platform.security.chain.SecurityConfiguration
import com.g33ry.platform.security.edge.CloudflareAccessConfiguration
import com.g33ry.platform.security.edge.CompositeEdgeConfiguration
import com.g33ry.platform.security.edge.EdgeChainConfiguration
import com.g33ry.platform.security.edge.LocalEdgeConfiguration
import com.g33ry.platform.security.edge.OidcEdgeConfiguration
import com.g33ry.platform.security.error.ProblemDetailAccessDeniedHandler
import com.g33ry.platform.security.error.ProblemDetailAuthEntryPoint
import com.g33ry.platform.web.error.Problems
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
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
 */
@AutoConfiguration
@Import(
    MethodSecurityConfiguration::class,
    SecurityConfiguration::class,
    CloudflareAccessConfiguration::class,
    OidcEdgeConfiguration::class,
    LocalEdgeConfiguration::class,
    CompositeEdgeConfiguration::class,
    EdgeChainConfiguration::class,
)
@EnableConfigurationProperties(PlatformSecurityProperties::class)
class PlatformSecurityAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    fun edgeConfigurationGuard(
        environment: Environment,
        properties: PlatformSecurityProperties,
    ): EdgeConfigurationGuard = EdgeConfigurationGuard(environment, properties)

    @Bean
    @ConditionalOnMissingBean(RoleAuthorityReader::class)
    fun jdbcRoleAuthorityReader(jdbcTemplate: JdbcTemplate): RoleAuthorityReader = JdbcRoleAuthorityReader(jdbcTemplate)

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
