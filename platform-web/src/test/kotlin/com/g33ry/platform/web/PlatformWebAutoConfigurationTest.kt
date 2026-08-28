package com.g33ry.platform.web

import com.fasterxml.jackson.databind.ObjectMapper
import com.g33ry.platform.observability.ObservabilityAutoConfiguration
import com.g33ry.platform.web.idempotency.IdempotencyKeyFilter
import jakarta.servlet.Filter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import java.time.Clock

class PlatformWebAutoConfigurationTest {
    @Configuration(proxyBeanMethods = false)
    class Deps {
        @Bean fun clock(): Clock = Clock.systemUTC()

        @Bean fun objectMapper(): ObjectMapper = ObjectMapper()

        @Bean fun jdbcTemplate(): JdbcTemplate = JdbcTemplate(SimpleDriverDataSource())

        @Bean fun requestMappingHandlerMapping(): RequestMappingHandlerMapping = RequestMappingHandlerMapping()

        @Bean fun unrelatedFilter(): Filter = Filter { req, resp, chain -> chain.doFilter(req, resp) }
    }

    @Test
    fun `idempotency filter registers alongside other Filter beans including the MDC filter`() {
        WebApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    ObservabilityAutoConfiguration::class.java,
                    PlatformWebAutoConfiguration::class.java,
                ),
            ).withUserConfiguration(Deps::class.java)
            .run { ctx ->
                assertThat(ctx).hasSingleBean(IdempotencyKeyFilter::class.java)
                assertThat(ctx).hasBean("idempotencyKeyFilter")
                assertThat(ctx).hasBean("requestContextMdcFilter")
                assertThat(ctx.getBeansOfType(Filter::class.java)).hasSizeGreaterThanOrEqualTo(3)
            }
    }
}
