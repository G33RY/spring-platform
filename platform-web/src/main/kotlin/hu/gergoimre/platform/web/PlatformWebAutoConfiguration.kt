package hu.gergoimre.platform.web

import com.fasterxml.jackson.annotation.JsonInclude
import hu.gergoimre.platform.web.error.FrameworkExceptionHandler
import hu.gergoimre.platform.web.error.ProblemDetailLocalizer
import hu.gergoimre.platform.web.error.Problems
import hu.gergoimre.platform.web.idempotency.IdempotencyKeyFilter
import hu.gergoimre.platform.web.idempotency.IdempotencyKeyPurger
import hu.gergoimre.platform.web.idempotency.IdempotencyStore
import hu.gergoimre.platform.web.idempotency.JdbcIdempotencyStore
import hu.gergoimre.platform.web.json.MoneyJacksonModule
import hu.gergoimre.platform.web.security.AppPrincipalArgumentResolver
import io.micrometer.tracing.Tracer
import jakarta.servlet.Filter
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigureAfter
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * Auto-configuration for spring-platform's web layer: [Problems] with its [ProblemDetailLocalizer],
 * [FrameworkExceptionHandler],
 * Jackson defaults, [MoneyJacksonModule], the [AppPrincipalArgumentResolver], and — when a [JdbcTemplate] bean
 * is present and `platform.web.idempotency.enabled` is not `false` — the
 * [IdempotencyKeyFilter] (servlet web applications only), plus the opt-in [IdempotencyKeyPurger]
 * (`platform.web.idempotency.purge.enabled`). Every bean is `@ConditionalOnMissingBean`, so a consuming
 * project can override any piece.
 */
@AutoConfiguration
@AutoConfigureAfter(DataSourceAutoConfiguration::class, JdbcTemplateAutoConfiguration::class)
@EnableConfigurationProperties(PlatformWebProperties::class)
class PlatformWebAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    fun problemDetailLocalizer(): ProblemDetailLocalizer = ProblemDetailLocalizer.DEFAULT

    @Bean
    @ConditionalOnMissingBean
    fun problems(
        clock: Clock,
        tracerProvider: ObjectProvider<Tracer>,
        localizer: ProblemDetailLocalizer,
    ): Problems = Problems(clock, tracerProvider, localizer)

    @Bean
    @ConditionalOnMissingBean
    fun frameworkExceptionHandler(problems: Problems): FrameworkExceptionHandler = FrameworkExceptionHandler(problems)

    // Name-scoped: JsonMapperBuilderCustomizer beans are meant to coexist (Boot applies
    // every one it finds), so a type-scoped check would back off the moment a project
    // defines any other customizer for an unrelated reason.
    @Bean
    @ConditionalOnMissingBean(name = ["platformJacksonCustomizer"])
    fun platformJacksonCustomizer(): JsonMapperBuilderCustomizer =
        JsonMapperBuilderCustomizer { builder ->
            builder.changeDefaultPropertyInclusion { it.withValueInclusion(JsonInclude.Include.NON_NULL) }
            builder.disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            builder.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        }

    // Name-scoped for the same reason: Boot registers every JacksonModule bean it finds.
    @Bean
    @ConditionalOnMissingBean(name = ["platformMoneyJacksonModule"])
    @ConditionalOnProperty(
        prefix = "platform.web.json.money",
        name = ["enabled"],
        havingValue = "true",
        matchIfMissing = true,
    )
    fun platformMoneyJacksonModule(): MoneyJacksonModule = MoneyJacksonModule()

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
        objectMapper: JsonMapper,
    ): IdempotencyStore = JdbcIdempotencyStore(jdbcTemplate, objectMapper)

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(JdbcTemplate::class)
    @ConditionalOnProperty(prefix = "platform.web.idempotency.purge", name = ["enabled"], havingValue = "true")
    fun idempotencyKeyPurger(
        jdbcTemplate: JdbcTemplate,
        clock: Clock,
        properties: PlatformWebProperties,
    ): IdempotencyKeyPurger {
        val purge = properties.idempotency.purge
        return IdempotencyKeyPurger(jdbcTemplate, clock, purge.retention, purge.interval)
    }

    // Servlet-only: the filter reads Spring MVC's handler mapping, which a non-web run
    // (a migrate-only job with spring.main.web-application-type=none) does not have.
    @Bean
    @ConditionalOnMissingBean(name = ["idempotencyKeyFilter"])
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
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
        objectMapper: JsonMapper,
    ): Filter = IdempotencyKeyFilter(store, handlerMapping, clock, properties.idempotency.ttl, problems, objectMapper)
}
