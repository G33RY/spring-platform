package com.g33ry.platform.observability.time

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

class ClockConfigurationTest {
    private val contextRunner =
        ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ClockConfiguration::class.java))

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

    @Configuration
    private class CustomClockConfiguration {
        @Bean
        fun clock(): Clock = FIXED

        companion object {
            val FIXED: Clock = Clock.fixed(java.time.Instant.EPOCH, java.time.ZoneOffset.UTC)
        }
    }
}
