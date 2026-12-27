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
    fun `platform-web registers no Money serializer of its own`() {
        runner.run { ctx -> assertThat(ctx).doesNotHaveBean(MoneyJacksonModule::class.java) }
    }

    @Test
    fun `an application that declares the module gets the platform shape from Boot's JsonMapper`() {
        runner
            .withBean(MoneyJacksonModule::class.java, { MoneyJacksonModule() })
            .run { ctx ->
                val mapper = ctx.getBean(JsonMapper::class.java)
                val json = mapper.writeValueAsString(Money(BigDecimal("5.00"), CurrencyCode.EUR))

                assertThat(json).isEqualTo("""{"amount":"5.00","currency":"EUR"}""")
            }
    }
}
