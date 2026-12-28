package hu.gergoimre.platform.security

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ReactiveWebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class ReactiveTestApp {
    @Bean
    fun clock(): Clock = Clock.systemUTC()
}

/** platform-security secures servlet applications only; a reactive one must not start unsecured. */
class PlatformSecurityReactiveApplicationTest {
    @Test
    fun `a reactive web application refuses to start, saying platform-security is servlet-only`() {
        ReactiveWebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(PlatformSecurityAutoConfiguration::class.java))
            .withUserConfiguration(ReactiveTestApp::class.java)
            .withPropertyValues("platform.security.edge=local", "platform.security.schema.management=none")
            .run { context ->
                assertThat(context).hasFailed()
                assertThat(context.startupFailure)
                    .isInstanceOf(IllegalStateException::class.java)
                    .hasMessageContaining("platform-security secures servlet web applications only")
            }
    }
}
