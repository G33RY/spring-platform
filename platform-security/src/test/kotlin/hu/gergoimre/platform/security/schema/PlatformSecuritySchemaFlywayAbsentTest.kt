package hu.gergoimre.platform.security.schema

import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner

/**
 * [PlatformSecuritySchemaAutoConfiguration] is `@ConditionalOnClass(Flyway::class)`: a
 * consumer with no `flyway-core` on the classpath must boot exactly as before, with no
 * schema-management beans registered at all.
 */
class PlatformSecuritySchemaFlywayAbsentTest {
    @Test
    fun `boots fine with no schema-management beans when Flyway is absent from the classpath`() {
        ApplicationContextRunner()
            .withClassLoader(FilteredClassLoader(Flyway::class.java))
            .withConfiguration(AutoConfigurations.of(PlatformSecuritySchemaAutoConfiguration::class.java))
            .run { context: AssertableApplicationContext ->
                assertThat(context).hasNotFailed()
                assertThat(context).doesNotHaveBean(PlatformSecuritySchemaInitializer::class.java)
                assertThat(context).doesNotHaveBean("platformSecuritySchemaInitializer")
            }
    }
}
