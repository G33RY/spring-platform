package com.g33ry.platform.observability.time

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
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
 */
@Configuration
class ClockConfiguration {
    @Bean
    @ConditionalOnMissingBean(Clock::class)
    @ConditionalOnProperty(name = ["platform.clock"], havingValue = "system", matchIfMissing = true)
    fun clock(): Clock = Clock.systemUTC()
}
