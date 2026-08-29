package com.g33ry.platform.observability.time

import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigureOrder
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.core.Ordered
import java.time.Clock

/**
 * The single source of "now" for a consuming application. This is the only file in
 * spring-platform allowed to construct a system clock — detekt's `ForbiddenMethodCall`
 * and every module's `ClockDisciplineTest` enforce that everywhere else, `Clock` is an
 * injected dependency, never constructed.
 *
 * `platform.clock=system` (the default) wires the real clock. A project's test
 * configuration overrides this bean (e.g. with [com.g33ry.platform.observability.test.MutableClock],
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
class PlatformClockAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(Clock::class)
    @ConditionalOnProperty(name = ["platform.clock"], havingValue = "system", matchIfMissing = true)
    fun clock(): Clock = Clock.systemUTC()
}
