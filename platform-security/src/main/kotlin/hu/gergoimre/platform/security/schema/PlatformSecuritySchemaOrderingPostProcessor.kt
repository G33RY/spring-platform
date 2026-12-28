package hu.gergoimre.platform.security.schema

import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory

internal const val PLATFORM_SECURITY_SCHEMA_INITIALIZER_BEAN_NAME = "platformSecuritySchemaInitializer"

private val DEPENDENT_BEAN_NAMES = listOf("jdbcRoleAuthorityReader", "permissionRegistry", "flywayInitializer")

/**
 * Adds `dependsOn(platformSecuritySchemaInitializer)` to [DEPENDENT_BEAN_NAMES] when
 * present, so platform-security's own schema migration always completes before
 * `JdbcRoleAuthorityReader`/`PermissionRegistry` are created and before the
 * application's own Flyway (`FlywayMigrationInitializer` / `flywayInitializer`) runs -
 * all may read or reference `roles`/`role_permissions`. A plain
 * `BeanFactoryPostProcessor` (not `BeanDefinitionRegistryPostProcessor`), registered
 * from a `static`/`@JvmStatic` factory method so it doesn't force early instantiation of
 * its declaring `@Configuration` class.
 */
internal class PlatformSecuritySchemaOrderingPostProcessor : BeanFactoryPostProcessor {
    // A Java `String...` vararg; the array is a tiny, one-time list of dependent bean names.
    @Suppress("SpreadOperator")
    override fun postProcessBeanFactory(beanFactory: ConfigurableListableBeanFactory) {
        if (!beanFactory.containsBeanDefinition(PLATFORM_SECURITY_SCHEMA_INITIALIZER_BEAN_NAME)) return

        DEPENDENT_BEAN_NAMES
            .filter { beanFactory.containsBeanDefinition(it) }
            .forEach { beanName ->
                val definition = beanFactory.getBeanDefinition(beanName)
                val dependsOn = definition.dependsOn?.toMutableList() ?: mutableListOf()
                if (PLATFORM_SECURITY_SCHEMA_INITIALIZER_BEAN_NAME !in dependsOn) {
                    dependsOn.add(PLATFORM_SECURITY_SCHEMA_INITIALIZER_BEAN_NAME)
                    definition.setDependsOn(*dependsOn.toTypedArray())
                }
            }
    }
}
