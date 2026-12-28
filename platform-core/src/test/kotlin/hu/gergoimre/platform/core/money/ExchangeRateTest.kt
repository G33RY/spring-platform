package hu.gergoimre.platform.core.money

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.math.RoundingMode

class ExchangeRateTest {
    private val eur = CurrencyCode.EUR
    private val huf = CurrencyCode.HUF
    private val usd = CurrencyCode.USD
    private val eurToHuf = ExchangeRate(eur, huf, BigDecimal("391.25"))

    @Test
    fun `convert multiplies by the rate into the target currency without rounding`() {
        val converted = Money(BigDecimal("123.45"), eur).convert(eurToHuf)

        assertThat(converted.currency).isEqualTo(huf)
        assertThat(converted.amount.toString()).isEqualTo("48299.8125")
    }

    @Test
    fun `a converted amount is rounded only when the caller asks`() {
        val payable = Money(BigDecimal("123.45"), eur).convert(eurToHuf).roundedTo(0, RoundingMode.HALF_UP)

        assertThat(payable).isEqualTo(Money(BigDecimal("48300"), huf))
    }

    @Test
    fun `convert keeps the sign of a negative amount`() {
        val converted = Money(BigDecimal("-10"), eur).convert(eurToHuf)

        assertThat(converted).isEqualTo(Money(BigDecimal("-3912.50"), huf))
    }

    @Test
    fun `convert with a rate from another currency throws a currency mismatch naming both`() {
        assertThatThrownBy { Money(BigDecimal.TEN, usd).convert(eurToHuf) }
            .isInstanceOf(CurrencyMismatchException::class.java)
            .hasMessage("Cannot convert USD with a EUR to HUF rate")
            .satisfies({
                val mismatch = it as CurrencyMismatchException
                assertThat(mismatch.left).isEqualTo(usd)
                assertThat(mismatch.right).isEqualTo(eur)
            })
    }

    @Test
    fun `a rate must be positive`() {
        assertThatThrownBy { ExchangeRate(eur, huf, BigDecimal.ZERO) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { ExchangeRate(eur, huf, BigDecimal("-1")) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `a rate between the same currency must be one`() {
        assertThatThrownBy { ExchangeRate(eur, eur, BigDecimal("2")) }
            .isInstanceOf(IllegalArgumentException::class.java)

        val identity = ExchangeRate(eur, eur, BigDecimal("1.000"))

        assertThat(Money(BigDecimal("5"), eur).convert(identity)).isEqualTo(Money(BigDecimal("5"), eur))
    }

    @Test
    fun `equality compares the rate by numeric value`() {
        val sameRate = ExchangeRate(eur, huf, BigDecimal("391.2500"))

        assertThat(sameRate).isEqualTo(eurToHuf)
        assertThat(sameRate.hashCode()).isEqualTo(eurToHuf.hashCode())
        assertThat(ExchangeRate(huf, eur, BigDecimal("391.25"))).isNotEqualTo(eurToHuf)
    }

    @Test
    fun `toString reads as one unit of the source currency`() {
        assertThat(eurToHuf.toString()).isEqualTo("1 EUR = 391.25 HUF")
    }

    @Test
    fun `a rate quoted per 100 units converts exactly`() {
        val jpyPer100 = ExchangeRate(CurrencyCode.JPY, huf, BigDecimal("251.48"), unit = 100)

        val converted = Money(BigDecimal("12345"), CurrencyCode.JPY).convert(jpyPer100)

        assertThat(converted.amount).isEqualByComparingTo("31045.206")
        assertThat(converted.currency).isEqualTo(huf)
        assertThat(jpyPer100.perUnit).isEqualByComparingTo("2.5148")
        assertThat(jpyPer100.toString()).isEqualTo("100 JPY = 251.48 HUF")
    }

    @Test
    fun `a unit that is not a power of ten converts to 34 significant digits`() {
        val perThree = ExchangeRate(eur, huf, BigDecimal("1"), unit = 3)

        val converted = Money(BigDecimal("1"), eur).convert(perThree)

        assertThat(converted.amount.toPlainString()).isEqualTo("0.3333333333333333333333333333333333")
    }

    @Test
    fun `rates with different units but the same value per unit are equal`() {
        val per100 = ExchangeRate(CurrencyCode.JPY, huf, BigDecimal("251.48"), unit = 100)
        val perOne = ExchangeRate(CurrencyCode.JPY, huf, BigDecimal("2.5148"))
        val per3 = ExchangeRate(CurrencyCode.JPY, huf, BigDecimal("7.5444"), unit = 3)

        assertThat(per100).isEqualTo(perOne).isEqualTo(per3)
        assertThat(per100.hashCode()).isEqualTo(perOne.hashCode()).isEqualTo(per3.hashCode())
        assertThat(ExchangeRate(CurrencyCode.JPY, huf, BigDecimal("251.48"), unit = 10)).isNotEqualTo(per100)
    }

    @Test
    fun `a unit below one is rejected and a same-currency rate must equal its unit`() {
        assertThatThrownBy { ExchangeRate(eur, huf, BigDecimal.ONE, unit = 0) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { ExchangeRate(eur, eur, BigDecimal.ONE, unit = 100) }
            .isInstanceOf(IllegalArgumentException::class.java)

        assertThat(ExchangeRate(eur, eur, BigDecimal("100"), unit = 100).perUnit).isEqualByComparingTo("1")
    }
}
