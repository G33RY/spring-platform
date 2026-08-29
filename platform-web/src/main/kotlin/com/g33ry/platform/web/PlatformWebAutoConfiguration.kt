package com.g33ry.platform.web

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.g33ry.platform.web.error.FrameworkExceptionHandler
import com.g33ry.platform.web.error.Problems
import com.g33ry.platform.web.idempotency.IdempotencyKeyFilter
import com.g33ry.platform.web.idempotency.IdempotencyStore
import com.g33ry.platform.web.idempotency.JdbcIdempotencyStore
import com.g33ry.platform.web.security.AppPrincipalArgumentResolver
import io.micrometer.tracing.Tracer
import jakarta.servlet.Filter
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigureAfter
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.time.Clock

/**
 * Auto-configuration for spring-platform's web layer: [Problems], [FrameworkExceptionHandler],
 * Jackson defaults, the [AppPrincipalArgumentResolver], and — when a [JdbcTemplate] bean
 * is present and `platform.web.idempotency.enabled` is not `false` — the
 * [IdempotencyKeyFilter]. Every bean is `@ConditionalOnMissingBean`, so a consuming
 * project can override any piece.
 */
@AutoConfiguration
@AutoConfigureAfter(DataSourceAutoConfiguration::class, JdbcTemplateAutoConfiguration::class)
@EnableConfigurationProperties(PlatformWebProperties::class)
class PlatformWebAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    fun problems(
        clock: Clock,
        tracerProvider: ObjectProvider<Tracer>,
    ): Problems = Problems(clock, tracerProvider)

    @Bean
    @ConditionalOnMissingBean
    fun frameworkExceptionHandler(problems: Problems): FrameworkExceptionHandler = FrameworkExceptionHandler(problems)

    // Name-scoped: Jackson2ObjectMapperBuilderCustomizer beans are meant to coexist (Boot
    // applies every one it finds), so a type-scoped check would back off the moment a
    // project defines any other customizer for an unrelated reason.
    @Bean
    @ConditionalOnMissingBean(name = ["platformJacksonCustomizer"])
    fun platformJacksonCustomizer(): Jackson2ObjectMapperBuilderCustomizer =
        Jackson2ObjectMapperBuilderCustomizer { builder ->
            builder.serializationInclusion(JsonInclude.Include.NON_NULL)
            builder.featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            builder.featuresToDisable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        }

    @Bean
    @ConditionalOnMissingBean
    fun appPrincipalArgumentResolver(): AppPrincipalArgumentResolver = AppPrincipalArgumentResolver()

    // Not @ConditionalOnMissingBean: WebMvcConfigurer beans are additive by design (Spring
    // applies every one registered), so backing off here for an unrelated project-defined
    // configurer would silently drop AppPrincipal resolution.
    @Bean
    fun appPrincipalWebMvcConfigurer(resolver: AppPrincipalArgumentResolver): WebMvcConfigurer =
        object : WebMvcConfigurer {
            override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
                resolvers.add(resolver)
            }
        }

    @Bean
    @ConditionalOnMissingBean(IdempotencyStore::class)
    @ConditionalOnBean(JdbcTemplate::class)
    fun jdbcIdempotencyStore(
        jdbcTemplate: JdbcTemplate,
        objectMapper: ObjectMapper,
    ): IdempotencyStore = JdbcIdempotencyStore(jdbcTemplate, objectMapper)

    @Bean
    @ConditionalOnMissingBean(name = ["idempotencyKeyFilter"])
    @ConditionalOnBean(IdempotencyStore::class)
    @ConditionalOnProperty(
        prefix = "platform.web.idempotency",
        name = ["enabled"],
        havingValue = "true",
        matchIfMissing = true,
    )
    fun idempotencyKeyFilter(
        store: IdempotencyStore,
        // Qualified: when Actuator's @ControllerEndpoint support is on the classpath it
        // registers a second RequestMappingHandlerMapping bean
        // ("controllerEndpointHandlerMapping"), which would otherwise make this
        // injection point ambiguous.
        @Qualifier("requestMappingHandlerMapping") handlerMapping: RequestMappingHandlerMapping,
        clock: Clock,
        properties: PlatformWebProperties,
        problems: Problems,
        objectMapper: ObjectMapper,
    ): Filter = IdempotencyKeyFilter(store, handlerMapping, clock, properties.idempotency.ttl, problems, objectMapper)
}
