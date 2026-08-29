package com.g33ry.platform.observability.time

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

class PlatformClockAutoConfigurationTest {
    private val contextRunner =
        ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PlatformClockAutoConfiguration::class.java))

    @Test
    fun `wires a system clock by default`() {
        contextRunner.run { context: AssertableApplicationContext ->
            assertThat(context).hasSingleBean(Clock::class.java)
            assertThat(context.getBean(Clock::class.java).instant()).isNotNull()
        }
    }

    @Test
    fun `platform clock=system also wires a system clock`() {
        contextRunner
            .withPropertyValues("platform.clock=system")
            .run { context: AssertableApplicationContext -> assertThat(context).hasSingleBean(Clock::class.java) }
    }

    @Test
    fun `a different platform-clock value does not wire the default bean`() {
        contextRunner
            .withPropertyValues("platform.clock=mutable")
            .run { context: AssertableApplicationContext -> assertThat(context).doesNotHaveBean(Clock::class.java) }
    }

    @Test
    fun `a project-supplied Clock bean always wins`() {
        contextRunner
            .withUserConfiguration(CustomClockConfiguration::class.java)
            .run { context: AssertableApplicationContext ->
                assertThat(context).hasSingleBean(Clock::class.java)
                assertThat(context.getBean(Clock::class.java)).isSameAs(CustomClockConfiguration.FIXED)
            }
    }

    @Test
    fun `a later auto-configuration that requires a Clock to already exist sees it`() {
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    PlatformClockAutoConfiguration::class.java,
                    LateClockDependentAutoConfiguration::class.java,
                ),
            ).run { context: AssertableApplicationContext ->
                assertThat(context).hasSingleBean(Clock::class.java)
                // "clock" (this class's bean), not "fallbackClock": proves this
                // auto-configuration ran FIRST, so the other's own
                // @ConditionalOnMissingBean(Clock::class) already saw a Clock and backed
                // off — the exact failure mode an @AutoConfigureOrder regression produces.
                assertThat(context).hasBean("clock")
                assertThat(context).doesNotHaveBean("fallbackClock")
            }
    }

    @Configuration
    private class CustomClockConfiguration {
        @Bean
        fun clock(): Clock = FIXED

        companion object {
            val FIXED: Clock = Clock.fixed(java.time.Instant.EPOCH, java.time.ZoneOffset.UTC)
        }
    }

    /**
     * Stands in for a downstream auto-configuration (in this library or a consumer's)
     * that itself declares `@ConditionalOnMissingBean(Clock::class)` — the failure mode
     * the bug this test guards against produces: registered with no `@AutoConfigureOrder`,
     * so Boot processes it in default (alphabetically-close-to-arbitrary) order relative
     * to [PlatformClockAutoConfiguration] unless that class's `@AutoConfigureOrder`
     * guarantees it runs first.
     */
    @AutoConfiguration
    private class LateClockDependentAutoConfiguration {
        @Bean
        @ConditionalOnMissingBean(Clock::class)
        fun fallbackClock(): Clock = Clock.systemUTC()
    }
}
