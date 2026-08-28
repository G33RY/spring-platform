package com.g33ry.platform.core.money

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.Currency

class MoneyTest {
    private val usd: Currency = Currency.getInstance("USD")
    private val eur: Currency = Currency.getInstance("EUR")

    @Test
    fun `equality compares by numeric value, not BigDecimal scale`() {
        assertThat(Money.of("1.10", "USD")).isEqualTo(Money.of("1.1", "USD"))
        assertThat(Money.of("1.10", "USD").hashCode()).isEqualTo(Money.of("1.1", "USD").hashCode())
    }

    @Test
    fun `different amounts are not equal`() {
        assertThat(Money.of("1.10", "USD")).isNotEqualTo(Money.of("1.20", "USD"))
    }

    @Test
    fun `same currency arithmetic`() {
        val sum = Money(BigDecimal("10.00"), usd) + Money(BigDecimal("5.50"), usd)
        assertThat(sum).isEqualTo(Money(BigDecimal("15.50"), usd))

        val diff = Money(BigDecimal("10.00"), usd) - Money(BigDecimal("5.50"), usd)
        assertThat(diff).isEqualTo(Money(BigDecimal("4.50"), usd))

        val scaled = Money(BigDecimal("10.00"), usd) * 3
        assertThat(scaled).isEqualTo(Money(BigDecimal("30.00"), usd))

        assertThat(-Money(BigDecimal("10.00"), usd)).isEqualTo(Money(BigDecimal("-10.00"), usd))
    }

    @Test
    fun `cross-currency addition throws`() {
        assertThatThrownBy { Money(BigDecimal.TEN, usd) + Money(BigDecimal.TEN, eur) }
            .isInstanceOf(CurrencyMismatchException::class.java)
            .hasMessageContaining("USD")
            .hasMessageContaining("EUR")
    }

    @Test
    fun `cross-currency subtraction throws`() {
        assertThatThrownBy { Money(BigDecimal.TEN, usd) - Money(BigDecimal.TEN, eur) }
            .isInstanceOf(CurrencyMismatchException::class.java)
    }

    @Test
    fun `cross-currency comparison throws`() {
        assertThatThrownBy { Money(BigDecimal.TEN, usd) < Money(BigDecimal.TEN, eur) }
            .isInstanceOf(CurrencyMismatchException::class.java)
    }

    @Test
    fun `same-currency comparison orders by amount`() {
        assertThat(Money(BigDecimal("5"), usd) < Money(BigDecimal("10"), usd)).isTrue()
        assertThat(Money(BigDecimal("10"), usd) < Money(BigDecimal("5"), usd)).isFalse()
    }

    @Test
    fun `zero is zero in the given currency`() {
        assertThat(Money.zero(usd)).isEqualTo(Money(BigDecimal.ZERO, usd))
    }
}
