package com.g33ry.platform.web.json

import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money
import com.g33ry.platform.observability.ObservabilityAutoConfiguration
import com.g33ry.platform.observability.time.PlatformClockAutoConfiguration
import com.g33ry.platform.web.PlatformWebAutoConfiguration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal

class MoneyJacksonAutoConfigurationTest {
    private val runner =
        WebApplicationContextRunner().withConfiguration(
            AutoConfigurations.of(
                PlatformClockAutoConfiguration::class.java,
                ObservabilityAutoConfiguration::class.java,
                PlatformWebAutoConfiguration::class.java,
                JacksonAutoConfiguration::class.java,
            ),
        )

    @Test
    fun `Boot's JsonMapper writes Money in the platform shape`() {
        runner.run { ctx ->
            assertThat(ctx).hasBean("platformMoneyJacksonModule")

            val mapper = ctx.getBean(JsonMapper::class.java)
            val json = mapper.writeValueAsString(Money(BigDecimal("5.00"), CurrencyCode.EUR))

            assertThat(json).isEqualTo("""{"amount":"5.00","currency":"EUR"}""")
        }
    }

    @Test
    fun `platform-web json money enabled false leaves Money to Jackson's default bean shape`() {
        runner.withPropertyValues("platform.web.json.money.enabled=false").run { ctx ->
            assertThat(ctx).doesNotHaveBean("platformMoneyJacksonModule")

            val mapper = ctx.getBean(JsonMapper::class.java)
            val json = mapper.writeValueAsString(Money(BigDecimal("5.00"), CurrencyCode.EUR))

            assertThat(json).contains("\"amount\":5.00")
        }
    }

    @Test
    fun `a project's own platformMoneyJacksonModule bean replaces the default`() {
        runner
            .withBean("platformMoneyJacksonModule", MoneyJacksonModule::class.java, { MoneyJacksonModule() })
            .run { ctx -> assertThat(ctx).hasSingleBean(MoneyJacksonModule::class.java) }
    }
}
