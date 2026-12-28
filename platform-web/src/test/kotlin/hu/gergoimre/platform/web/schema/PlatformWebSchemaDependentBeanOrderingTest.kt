package hu.gergoimre.platform.web.schema

import hu.gergoimre.platform.web.PlatformWebAutoConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory
import org.springframework.beans.factory.config.InstantiationAwareBeanPostProcessor
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import javax.sql.DataSource

/**
 * Proves [PlatformWebSchemaOrderingPostProcessor] wires `dependsOn(platformWebSchemaInitializer)`
 * onto the REAL `jdbcIdempotencyStore` bean definition registered by
 * [PlatformWebAutoConfiguration] - so a rename of that `@Bean` method, or a typo in the
 * post-processor's name list, fails here instead of surfacing as
 * "relation idempotency_keys does not exist" at a consumer's first boot.
 *
 * Bean definitions are inspected once every `BeanFactoryPostProcessor` has completed
 * (signalled by Spring instantiating its first `BeanPostProcessor` bean) and refresh is
 * then aborted before any ordinary singleton is instantiated, so no database is needed.
 */
class PlatformWebSchemaDependentBeanOrderingTest {
    @Test
    fun `jdbcIdempotencyStore depends on platformWebSchemaInitializer`() {
        val captured = DependsOnCapture()
        ApplicationContextRunner()
            .withInitializer { captured.attachTo(it.beanFactory) }
            .withBean(DataSource::class.java, { mock(DataSource::class.java) })
            .withConfiguration(
                AutoConfigurations.of(
                    JdbcTemplateAutoConfiguration::class.java,
                    PlatformWebAutoConfiguration::class.java,
                    PlatformWebSchemaAutoConfiguration::class.java,
                ),
            ).run { context ->
                assertThat(context.startupFailure).rootCause().isInstanceOf(AbortRefresh::class.java)
                assertThat(captured.dependsOn).containsKey("jdbcIdempotencyStore")
                assertThat(captured.dependsOn.getValue("jdbcIdempotencyStore"))
                    .contains(PLATFORM_WEB_SCHEMA_INITIALIZER_BEAN_NAME)
            }
    }

    private class AbortRefresh : RuntimeException("bean definitions captured; aborting refresh")

    private class DependsOnCapture : InstantiationAwareBeanPostProcessor {
        val dependsOn = mutableMapOf<String, List<String>>()
        private lateinit var beanFactory: ConfigurableListableBeanFactory

        fun attachTo(beanFactory: ConfigurableListableBeanFactory) {
            this.beanFactory = beanFactory
            beanFactory.addBeanPostProcessor(this)
        }

        override fun postProcessBeforeInstantiation(
            beanClass: Class<*>,
            beanName: String,
        ): Any? {
            if (!marksEndOfBeanFactoryPostProcessing(beanClass)) return null
            beanFactory.beanDefinitionNames.forEach { name ->
                dependsOn[name] =
                    beanFactory
                        .getBeanDefinition(name)
                        .dependsOn
                        ?.toList()
                        .orEmpty()
            }
            throw AbortRefresh()
        }

        // Spring instantiates BeanPostProcessor beans only once every
        // BeanFactoryPostProcessor (the module's ordering post-processor included) has
        // completed; ordinary beans can be created earlier, from inside another
        // BeanFactoryPostProcessor (e.g. EventListenerMethodProcessor).
        private fun marksEndOfBeanFactoryPostProcessing(beanClass: Class<*>): Boolean =
            BeanPostProcessor::class.java.isAssignableFrom(beanClass) &&
                !BeanFactoryPostProcessor::class.java.isAssignableFrom(beanClass)
    }
}
