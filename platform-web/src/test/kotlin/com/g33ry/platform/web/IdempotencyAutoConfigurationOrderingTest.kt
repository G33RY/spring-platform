package com.g33ry.platform.web

import com.fasterxml.jackson.databind.ObjectMapper
import com.g33ry.platform.web.idempotency.IdempotencyKeyFilter
import com.g33ry.platform.web.idempotency.IdempotencyStore
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Clock

/**
 * Regression test: [PlatformWebAutoConfiguration.jdbcIdempotencyStore]'s
 * `@ConditionalOnBean(JdbcTemplate::class)` used to be evaluated BEFORE Boot's own
 * `DataSourceAutoConfiguration`/`JdbcTemplateAutoConfiguration` had registered a
 * `JdbcTemplate`, because the class carried no `@AutoConfigureAfter` ordering — so the
 * condition was always false and the whole `Idempotency-Key` filter silently never
 * registered on a real consumer's classpath. [PlatformWebAutoConfigurationTest] supplies
 * its own `JdbcTemplate` bean directly, which side-steps ordering entirely; this test
 * instead lets Boot's autoconfiguration build the `JdbcTemplate` against a real
 * Postgres, the same way a consuming application does.
 */
@Testcontainers
class IdempotencyAutoConfigurationOrderingTest {
    @Configuration(proxyBeanMethods = false)
    class Deps {
        @Bean fun clock(): Clock = Clock.systemUTC()

        @Bean fun objectMapper(): ObjectMapper = ObjectMapper()

        @Bean fun requestMappingHandlerMapping(): RequestMappingHandlerMapping = RequestMappingHandlerMapping()
    }

    @Test
    fun `the idempotency store and filter register when Boot supplies the JdbcTemplate`() {
        ApplicationContextRunner()
            .withPropertyValues(
                "spring.datasource.url=${postgres.jdbcUrl}",
                "spring.datasource.username=${postgres.username}",
                "spring.datasource.password=${postgres.password}",
            ).withConfiguration(
                AutoConfigurations.of(
                    DataSourceAutoConfiguration::class.java,
                    JdbcTemplateAutoConfiguration::class.java,
                    PlatformWebAutoConfiguration::class.java,
                ),
            ).withUserConfiguration(Deps::class.java)
            .run { context: AssertableApplicationContext ->
                assertThat(context).hasSingleBean(IdempotencyStore::class.java)
                assertThat(context).hasSingleBean(IdempotencyKeyFilter::class.java)
                assertThat(context).hasBean("idempotencyKeyFilter")
            }
    }

    private companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
