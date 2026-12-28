package hu.gergoimre.platform.web.schema

import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory

internal const val PLATFORM_WEB_SCHEMA_INITIALIZER_BEAN_NAME = "platformWebSchemaInitializer"

private val DEPENDENT_BEAN_NAMES = listOf("jdbcIdempotencyStore", "flywayInitializer")

/**
 * Adds `dependsOn(platformWebSchemaInitializer)` to [DEPENDENT_BEAN_NAMES] when present,
 * so platform-web's own schema migration always completes before the `IdempotencyStore`
 * bean is created and before the application's own Flyway (`FlywayMigrationInitializer`
 * / `flywayInitializer`) runs - both may read or reference `idempotency_keys`. A plain
 * `BeanFactoryPostProcessor` (not `BeanDefinitionRegistryPostProcessor`), registered
 * from a `static`/`@JvmStatic` factory method so it doesn't force early instantiation of
 * its declaring `@Configuration` class.
 */
internal class PlatformWebSchemaOrderingPostProcessor : BeanFactoryPostProcessor {
    // A Java `String...` vararg; the array is a tiny, one-time list of dependent bean names.
    @Suppress("SpreadOperator")
    override fun postProcessBeanFactory(beanFactory: ConfigurableListableBeanFactory) {
        if (!beanFactory.containsBeanDefinition(PLATFORM_WEB_SCHEMA_INITIALIZER_BEAN_NAME)) return

        DEPENDENT_BEAN_NAMES
            .filter { beanFactory.containsBeanDefinition(it) }
            .forEach { beanName ->
                val definition = beanFactory.getBeanDefinition(beanName)
                val dependsOn = definition.dependsOn?.toMutableList() ?: mutableListOf()
                if (PLATFORM_WEB_SCHEMA_INITIALIZER_BEAN_NAME !in dependsOn) {
                    dependsOn.add(PLATFORM_WEB_SCHEMA_INITIALIZER_BEAN_NAME)
                    definition.setDependsOn(*dependsOn.toTypedArray())
                }
            }
    }
}
