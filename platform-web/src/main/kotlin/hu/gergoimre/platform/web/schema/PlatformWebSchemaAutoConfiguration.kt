package hu.gergoimre.platform.web.schema

import hu.gergoimre.platform.web.PlatformWebProperties
import org.flywaydb.core.Flyway
import org.springframework.beans.factory.config.BeanFactoryPostProcessor
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.AutoConfigureAfter
import org.springframework.boot.autoconfigure.AutoConfigureBefore
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.flyway.autoconfigure.FlywayAutoConfiguration
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration
import org.springframework.context.annotation.Bean
import javax.sql.DataSource

/**
 * Optional auto-configuration for platform-web's own schema migration
 * ([PlatformWebSchemaInitializer]) - active only when Flyway is on the classpath
 * (`@ConditionalOnClass`), so a consumer without `flyway-core` is completely untouched.
 * See README's schema migrations section for `platform.web.schema.management`.
 */
@AutoConfiguration
@ConditionalOnClass(Flyway::class)
@AutoConfigureAfter(DataSourceAutoConfiguration::class)
@AutoConfigureBefore(FlywayAutoConfiguration::class)
@EnableConfigurationProperties(PlatformWebProperties::class)
class PlatformWebSchemaAutoConfiguration {
    @Bean(name = [PLATFORM_WEB_SCHEMA_INITIALIZER_BEAN_NAME])
    @ConditionalOnMissingBean
    @ConditionalOnBean(DataSource::class)
    fun platformWebSchemaInitializer(
        dataSource: DataSource,
        properties: PlatformWebProperties,
    ): PlatformWebSchemaInitializer = PlatformWebSchemaInitializer(dataSource, properties.schema.management)

    companion object {
        // A static factory method: a non-static @Bean method returning a
        // BeanFactoryPostProcessor would force early instantiation of this
        // @Configuration class itself, which Spring warns is ineligible for full
        // BeanPostProcessor treatment.
        @Bean
        @JvmStatic
        fun webSchemaOrdering(): BeanFactoryPostProcessor = PlatformWebSchemaOrderingPostProcessor()
    }
}
