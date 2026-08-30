package com.g33ry.platform.examples.singletenant

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MoneyDtoTest {
    private val objectMapper = ObjectMapper().registerKotlinModule()

    @Test
    fun `a Money-carrying DTO round-trips through JSON as amount and currency name`() {
        val money = Money(BigDecimal("10.00"), CurrencyCode.EUR)

        val json = objectMapper.writeValueAsString(money.toDto())

        assertThat(json).isEqualTo("""{"amount":"10.00","currency":"EUR"}""")
        assertThat(objectMapper.readValue(json, MoneyDto::class.java).toMoney()).isEqualTo(money)
    }
}
