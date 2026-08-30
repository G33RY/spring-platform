package com.g33ry.platform.core.money

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode

class MoneyTest {
    private val usd = CurrencyCode.USD
    private val eur = CurrencyCode.EUR
    private val jpy = CurrencyCode.JPY
    private val kwd = CurrencyCode.KWD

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

    @Test
    fun `of resolves a CurrencyCode directly`() {
        assertThat(Money.of("19.99", CurrencyCode.USD)).isEqualTo(Money.of("19.99", "USD"))
    }

    @Test
    fun `of rejects an unrecognised currency code with a PlatformException`() {
        assertThatThrownBy { Money.of("10.00", "ZZZ") }
            .isInstanceOf(com.g33ry.platform.core.error.PlatformException::class.java)
            .satisfies({ e ->
                val ex = e as com.g33ry.platform.core.error.PlatformException
                assertThat(ex.errorType).isEqualTo(MoneyError.UNKNOWN_CURRENCY)
                assertThat(ex.errorType.code).isEqualTo("money.unknown_currency")
                assertThat(ex.errorType.status).isEqualTo(400)
            })
    }

    @Test
    fun `zero-decimal currency arithmetic`() {
        val sum = Money(BigDecimal("100"), jpy) + Money(BigDecimal("50"), jpy)
        assertThat(sum).isEqualTo(Money(BigDecimal("150"), jpy))
        assertThat(jpy.defaultFractionDigits).isZero()
    }

    @Test
    fun `three-decimal currency arithmetic`() {
        val sum = Money(BigDecimal("1.500"), kwd) + Money(BigDecimal("0.250"), kwd)
        assertThat(sum).isEqualTo(Money(BigDecimal("1.750"), kwd))
        assertThat(kwd.defaultFractionDigits).isEqualTo(3)
    }

    @Test
    fun `scaledToCurrency rounds to the currency's minor units`() {
        assertThat(Money(BigDecimal("19.995"), usd).scaledToCurrency())
            .isEqualTo(Money(BigDecimal("20.00"), usd))
        assertThat(Money(BigDecimal("125"), jpy).scaledToCurrency())
            .isEqualTo(Money(BigDecimal("125"), jpy))
        assertThat(Money(BigDecimal("19.995"), usd).scaledToCurrency(RoundingMode.DOWN))
            .isEqualTo(Money(BigDecimal("19.99"), usd))
    }

    @Test
    fun `scaledToCurrency throws money-no_minor_unit for a currency without a minor unit`() {
        for (fund in listOf(
            CurrencyCode.XBA,
            CurrencyCode.XBB,
            CurrencyCode.XBC,
            CurrencyCode.XBD,
            CurrencyCode.XDR,
            CurrencyCode.XSU,
            CurrencyCode.XUA,
        )) {
            assertThatThrownBy { Money(BigDecimal("125"), fund).scaledToCurrency() }
                .isInstanceOf(com.g33ry.platform.core.error.PlatformException::class.java)
                .satisfies({ e ->
                    val ex = e as com.g33ry.platform.core.error.PlatformException
                    assertThat(ex.errorType).isEqualTo(MoneyError.NO_MINOR_UNIT)
                    assertThat(ex.errorType.code).isEqualTo("money.no_minor_unit")
                    assertThat(ex.errorType.status).isEqualTo(500)
                    assertThat(ex.properties["currency"]).isEqualTo(fund.code)
                })
        }
    }

    @Test
    fun `scaledToCurrencyOrSelf passes a no-minor-unit currency through unchanged`() {
        val xdr = Money(BigDecimal("125.4321"), CurrencyCode.XDR)
        assertThat(xdr.scaledToCurrencyOrSelf()).isSameAs(xdr)

        assertThat(Money(BigDecimal("19.995"), usd).scaledToCurrencyOrSelf())
            .isEqualTo(Money(BigDecimal("20.00"), usd))
    }

    @Test
    @Suppress("DEPRECATION")
    fun `deprecated java-Currency constructor still works`() {
        val money = Money(BigDecimal("10.00"), java.util.Currency.getInstance("USD"))
        assertThat(money).isEqualTo(Money.of("10.00", "USD"))
    }
}
