package hu.gergoimre.platform.observability

import hu.gergoimre.platform.observability.logging.PrincipalRequestContextContributor
import hu.gergoimre.platform.observability.logging.RequestContextContributor
import hu.gergoimre.platform.observability.logging.RequestContextMdcFilter
import io.micrometer.core.instrument.Meter
import io.micrometer.core.instrument.Tag
import io.micrometer.core.instrument.config.MeterFilter
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig
import io.micrometer.observation.ObservationRegistry
import io.micrometer.observation.aop.ObservedAspect
import jakarta.servlet.Filter
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import java.time.Duration

private const val SLO_FAST_MS = 100L
private const val SLO_MEDIUM_MS = 500L
private const val SLO_SLOW_SECONDS = 2L

private val HTTP_SLO_BUCKETS =
    listOf(
        Duration.ofMillis(SLO_FAST_MS),
        Duration.ofMillis(SLO_MEDIUM_MS),
        Duration.ofSeconds(SLO_SLOW_SECONDS),
    )

/**
 * Auto-configuration for spring-platform's observability wiring: common metric tags,
 * HTTP SLO histogram buckets, [ObservedAspect] (requires AspectJ weaving — add
 * `spring-boot-starter-aop` to actually enable `@Observed`), the default
 * [RequestContextContributor], and the [RequestContextMdcFilter] that applies every
 * registered contributor. Every bean is `@ConditionalOnMissingBean`, so a consuming
 * project can override any piece. The `Clock` bean lives in its own, separately
 * ordered [hu.gergoimre.platform.observability.time.PlatformClockAutoConfiguration] —
 * see that class for why.
 */
@AutoConfiguration
@EnableConfigurationProperties(PlatformProperties::class)
class ObservabilityAutoConfiguration {
    // Name-scoped: httpServerRequestsSloCustomizer is also a MeterFilter bean, and a bare
    // @ConditionalOnMissingBean would back off here just because that other filter already
    // exists, silently dropping the common tag. Boot applies every MeterFilter bean, so both
    // coexist.
    @Bean
    @ConditionalOnMissingBean(name = ["platformCommonTags"])
    fun platformCommonTags(properties: PlatformProperties): MeterFilter =
        MeterFilter.commonTags(listOf(Tag.of("environment", properties.environment)))

    @Bean
    @ConditionalOnMissingBean(name = ["httpServerRequestsSloCustomizer"])
    fun httpServerRequestsSloCustomizer(): MeterFilter =
        object : MeterFilter {
            private val sloNanos = HTTP_SLO_BUCKETS.map { it.toNanos().toDouble() }.toDoubleArray()

            // A Java `double...` vararg; the array is a tiny, one-time 3-element list.
            @Suppress("SpreadOperator")
            override fun configure(
                id: Meter.Id,
                config: DistributionStatisticConfig,
            ): DistributionStatisticConfig =
                if (id.name == "http.server.requests") {
                    DistributionStatisticConfig
                        .builder()
                        .percentilesHistogram(true)
                        .serviceLevelObjectives(*sloNanos)
                        .build()
                        .merge(config)
                } else {
                    config
                }
        }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(name = ["org.aspectj.lang.ProceedingJoinPoint"])
    fun observedAspect(registry: ObservationRegistry): ObservedAspect = ObservedAspect(registry)

    // Name-scoped, not type-scoped: several RequestContextContributor beans are meant to
    // coexist (the default plus every project-registered one), so @ConditionalOnMissingBean
    // must not back off just because ANOTHER contributor bean already exists — only if a
    // project redefines THIS bean specifically.
    @Bean
    @ConditionalOnMissingBean(name = ["principalRequestContextContributor"])
    fun principalRequestContextContributor(): RequestContextContributor = PrincipalRequestContextContributor()

    @Bean
    @ConditionalOnMissingBean(name = ["requestContextMdcFilter"])
    fun requestContextMdcFilter(contributors: List<RequestContextContributor>): Filter {
        val filter: Filter = RequestContextMdcFilter(contributors)
        return filter
    }
}
