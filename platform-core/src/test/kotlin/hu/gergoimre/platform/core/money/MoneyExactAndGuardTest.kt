package hu.gergoimre.platform.core.money

import hu.gergoimre.platform.core.error.PlatformException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal

class MoneyExactAndGuardTest {
    private fun huf(amount: String) = Money(BigDecimal(amount), CurrencyCode.HUF)

    private fun eur(amount: String) = Money(BigDecimal(amount), CurrencyCode.EUR)

    @Test
    fun `amountInUnitsOf counts whole steps`() {
        assertThat(huf("25000").amountInUnitsOf(BigDecimal("1000")).toPlainString()).isEqualTo("25")
        assertThat(huf("-3000.00").amountInUnitsOf(BigDecimal("1000")).toPlainString()).isEqualTo("-3")
        assertThat(huf("0").amountInUnitsOf(BigDecimal("1000")).toPlainString()).isEqualTo("0")
        assertThat(eur("0.15").amountInUnitsOf(BigDecimal("0.05")).toPlainString()).isEqualTo("3")
    }

    @Test
    fun `amountInUnitsOf refuses an amount that is not a whole multiple, or a step that is not positive`() {
        assertThatThrownBy { huf("1500").amountInUnitsOf(BigDecimal("1000")) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("1500 HUF is not a whole multiple of 1000")
        assertThatThrownBy { huf("1000").amountInUnitsOf(BigDecimal.ZERO) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `ofUnits is the inverse of amountInUnitsOf`() {
        val vat = Money.ofUnits(BigDecimal("25"), BigDecimal("1000"), CurrencyCode.HUF)

        assertThat(vat).isEqualTo(huf("25000"))
        assertThat(vat.amount.toPlainString()).isEqualTo("25000")
        assertThat(vat.amountInUnitsOf(BigDecimal("1000"))).isEqualByComparingTo("25")
        assertThat(Money.ofUnits(BigDecimal("25"), BigDecimal("1E+3"), CurrencyCode.HUF).amount.toString())
            .isEqualTo("25000")
        assertThatThrownBy { Money.ofUnits(BigDecimal.ONE, BigDecimal("-1"), CurrencyCode.HUF) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `amountExact pads to the scale and never rounds`() {
        assertThat(huf("1234.5").amountExact(2).toPlainString()).isEqualTo("1234.50")
        assertThat(huf("1234.5000").amountExact(1).toPlainString()).isEqualTo("1234.5")
        assertThat(huf("1000").amountExact(0).toPlainString()).isEqualTo("1000")
        assertThatThrownBy { huf("1234.56").amountExact(1) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("1234.56 HUF has more than 1 fraction digits")
        assertThatThrownBy { huf("1").amountExact(-1) }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @ParameterizedTest(name = "{0} EUR has more decimals than EUR: {1}")
    @CsvSource("10.005, true", "10.50, false", "10.500, false", "10, false", "1E+3, false", "-0.001, true")
    fun `hasMoreDecimalsThanCurrency ignores trailing zeros`(
        amount: String,
        expected: Boolean,
    ) {
        assertThat(eur(amount).hasMoreDecimalsThanCurrency()).isEqualTo(expected)
    }

    @Test
    fun `hasMoreDecimalsThanCurrency on a currency with no minor unit is a no_minor_unit error`() {
        assertThatThrownBy { Money(BigDecimal("1.5"), CurrencyCode.XDR).hasMoreDecimalsThanCurrency() }
            .isInstanceOf(PlatformException::class.java)
            .extracting { (it as PlatformException).errorType }
            .isEqualTo(MoneyError.NO_MINOR_UNIT)
    }

    @Test
    fun `requireCurrency returns the amount in the expected currency and rejects any other`() {
        val base = huf("100")

        assertThat(base.requireCurrency(CurrencyCode.HUF)).isSameAs(base)
        assertThatThrownBy { eur("100").requireCurrency(CurrencyCode.HUF) }
            .isInstanceOf(CurrencyMismatchException::class.java)
            .hasMessage("Expected HUF, was EUR")
    }

    @Test
    fun `signum is the sign of the amount`() {
        assertThat(huf("-0.01").signum).isEqualTo(-1)
        assertThat(huf("0.00").signum).isZero()
        assertThat(huf("5").signum).isEqualTo(1)
    }
}
