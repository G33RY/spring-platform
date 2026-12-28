package hu.gergoimre.platform.observability

import hu.gergoimre.platform.observability.logging.PrincipalRequestContextContributor
import hu.gergoimre.platform.observability.logging.RequestContextContributor
import hu.gergoimre.platform.observability.time.PlatformClockAutoConfiguration
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.observation.ObservationRegistry
import io.micrometer.observation.aop.ObservedAspect
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

class ObservabilityAutoConfigurationTest {
    private val contextRunner =
        ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    PlatformClockAutoConfiguration::class.java,
                    ObservabilityAutoConfiguration::class.java,
                ),
            ).withUserConfiguration(
                MeterRegistryConfiguration::class.java,
                ObservationRegistryConfiguration::class.java,
            )

    @Test
    fun `wires a Clock, the default contributor, and the MDC filter`() {
        contextRunner.run { context: AssertableApplicationContext ->
            assertThat(context).hasSingleBean(Clock::class.java)
            assertThat(context).hasSingleBean(RequestContextContributor::class.java)
            assertThat(context.getBean(RequestContextContributor::class.java))
                .isInstanceOf(PrincipalRequestContextContributor::class.java)
            assertThat(context).hasSingleBean(Filter::class.java)
        }
    }

    @Test
    fun `wires an ObservedAspect since AspectJ is on the test classpath`() {
        contextRunner.run { context: AssertableApplicationContext ->
            assertThat(context).hasSingleBean(ObservedAspect::class.java)
        }
    }

    @Test
    fun `a project-supplied RequestContextContributor is used alongside the default`() {
        contextRunner
            .withUserConfiguration(ExtraContributorConfiguration::class.java)
            .run { context: AssertableApplicationContext ->
                assertThat(context.getBeansOfType(RequestContextContributor::class.java)).hasSize(2)
            }
    }

    @Configuration
    private class MeterRegistryConfiguration {
        @Bean
        fun meterRegistry() = SimpleMeterRegistry()
    }

    @Configuration
    private class ObservationRegistryConfiguration {
        @Bean
        fun observationRegistry(): ObservationRegistry = ObservationRegistry.create()
    }

    @Configuration
    private class ExtraContributorConfiguration {
        @Bean
        fun extraContributor(): RequestContextContributor = RequestContextContributor { emptyMap() }
    }
}
