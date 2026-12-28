package hu.gergoimre.platform.observability.time

import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigureOrder
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.core.Ordered
import org.springframework.core.env.Environment
import java.time.Clock

/**
 * The single source of "now" for a consuming application. This is the only file in
 * spring-platform allowed to construct a system clock — detekt's `ForbiddenMethodCall`
 * and every module's `ClockDisciplineTest` enforce that everywhere else, `Clock` is an
 * injected dependency, never constructed.
 *
 * It wires the system clock in `platform.clock.zone` (default UTC). A project's test
 * configuration overrides this bean (e.g. with [hu.gergoimre.platform.observability.test.MutableClock],
 * shipped in this artifact's testFixtures) — `@ConditionalOnMissingBean` means any
 * `Clock` bean a project defines itself always wins.
 *
 * Its own top-level `@AutoConfiguration`, ordered [Ordered.HIGHEST_PRECEDENCE]: any
 * other auto-configuration — in this library or a consumer's — that itself declares
 * `@ConditionalOnMissingBean(Clock::class)` must see this bean already registered, or
 * that condition evaluates before the `Clock` exists and is silently skipped.
 */
@AutoConfiguration
@AutoConfigureOrder(Ordered.HIGHEST_PRECEDENCE)
@EnableConfigurationProperties(PlatformClockProperties::class)
class PlatformClockAutoConfiguration(
    environment: Environment,
) {
    init {
        // Until 0.10.0 `platform.clock` was a scalar (`system`, or anything else to drop
        // this bean). Binding ignores it now, so a leftover would silently change nothing.
        val legacy = environment.getProperty("platform.clock")
        check(legacy == null) {
            "platform.clock=$legacy is no longer supported: remove it. The default Clock is the system " +
                "clock in platform.clock.zone (default UTC); for any other Clock, declare your own Clock bean."
        }
    }

    @Bean
    @ConditionalOnMissingBean(Clock::class)
    fun clock(properties: PlatformClockProperties): Clock = Clock.system(properties.zone)
}
