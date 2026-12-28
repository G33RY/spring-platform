package hu.gergoimre.platform.core.money

import hu.gergoimre.platform.core.error.PlatformException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

class MoneyDivisionTest {
    private val huf = CurrencyCode.HUF

    private fun huf(amount: String) = Money(BigDecimal(amount), huf)

    @ParameterizedTest(name = "VAT in {0} HUF gross at 27% is {1}")
    @CsvSource(
        "12700, 2700",
        "127, 27",
        "1000, 213",
        "-1000, -213",
        "100, 21",
        "0, 0",
    )
    fun `VAT contained in a gross amount`(
        gross: String,
        vat: String,
    ) {
        val contained = (huf(gross) * 27).div(127, 0, RoundingMode.HALF_UP)

        assertThat(contained).isEqualTo(huf(vat))
    }

    @Test
    fun `div rounds the quotient to the given scale with the given mode`() {
        val third = huf("100").div(BigDecimal("3"), 2, RoundingMode.HALF_UP)
        val twoThirdsUp = huf("200").div(BigDecimal("3"), 2, RoundingMode.UP)

        assertThat(third.amount.toString()).isEqualTo("33.33")
        assertThat(twoThirdsUp.amount.toString()).isEqualTo("66.67")
        assertThat(third.currency).isEqualTo(huf)
    }

    @Test
    fun `div distinguishes HALF_UP from HALF_EVEN at an exact half`() {
        assertThat(huf("5").div(2, 0, RoundingMode.HALF_UP)).isEqualTo(huf("3"))
        assertThat(huf("5").div(2, 0, RoundingMode.HALF_EVEN)).isEqualTo(huf("2"))
        assertThat(huf("-5").div(2, 0, RoundingMode.HALF_UP)).isEqualTo(huf("-3"))
        assertThat(huf("-5").div(2, 0, RoundingMode.HALF_EVEN)).isEqualTo(huf("-2"))
    }

    @Test
    fun `div by a negative divisor flips the sign`() {
        assertThat(huf("10").div(-4, 1, RoundingMode.HALF_UP)).isEqualTo(huf("-2.5"))
    }

    @Test
    fun `multiplying back an exact division gives the original amount`() {
        for (cents in -10_000..10_000 step 37) {
            val amount = Money(BigDecimal.valueOf(cents.toLong(), 2), CurrencyCode.EUR)
            for (divisor in listOf(1, 2, 4, 5, 8)) {
                assertThat(amount.div(divisor, 5, RoundingMode.UNNECESSARY) * divisor).isEqualTo(amount)
            }
        }
    }

    @Test
    fun `div by zero is a money_division_by_zero error`() {
        assertThatThrownBy { huf("100").div(BigDecimal("0.00"), 2, RoundingMode.HALF_UP) }
            .isInstanceOf(PlatformException::class.java)
            .extracting { (it as PlatformException).errorType }
            .isEqualTo(MoneyError.DIVISION_BY_ZERO)
    }

    @Test
    fun `div rejects a negative scale`() {
        assertThatThrownBy { huf("100").div(3, -1, RoundingMode.HALF_UP) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `ratioTo gives the share of one amount in another`() {
        val ratio = huf("750000").ratioTo(huf("1000000"), 4, RoundingMode.HALF_UP)
        val third = huf("1").ratioTo(huf("3"), 4, RoundingMode.HALF_UP)

        assertThat(ratio.toString()).isEqualTo("0.7500")
        assertThat(third.toString()).isEqualTo("0.3333")
    }

    @Test
    fun `ratioTo of a negative amount is negative`() {
        assertThat(huf("-250").ratioTo(huf("1000"), 2, RoundingMode.HALF_UP)).isEqualByComparingTo("-0.25")
    }

    @Test
    fun `ratioTo across currencies throws`() {
        assertThatThrownBy { huf("1").ratioTo(Money(BigDecimal.ONE, CurrencyCode.EUR), 2, RoundingMode.HALF_UP) }
            .isInstanceOf(CurrencyMismatchException::class.java)
    }

    @Test
    fun `ratioTo a zero amount is a money_division_by_zero error`() {
        assertThatThrownBy { huf("1").ratioTo(huf("0"), 2, RoundingMode.HALF_UP) }
            .isInstanceOf(PlatformException::class.java)
            .extracting { (it as PlatformException).errorType }
            .isEqualTo(MoneyError.DIVISION_BY_ZERO)
    }

    @Test
    fun `div by a Long divisor matches the Int and BigDecimal forms`() {
        val yearly = Money(BigDecimal("36500"), CurrencyCode.HUF)
        val days: Long = 365

        assertThat(yearly.div(days, 2, RoundingMode.HALF_UP)).isEqualTo(Money(BigDecimal("100"), CurrencyCode.HUF))
    }

    @Test
    fun `div and ratioTo to a precision keep significant digits, not fraction digits`() {
        val yearly = Money(BigDecimal("1000000"), CurrencyCode.HUF)
        val total = Money(BigDecimal("3"), CurrencyCode.HUF)

        assertThat(yearly.div(BigDecimal("365"), MathContext(7)).amount.toPlainString()).isEqualTo("2739.726")
        assertThat(Money(BigDecimal("1"), CurrencyCode.HUF).ratioTo(total, MathContext(5)).toPlainString())
            .isEqualTo("0.33333")
    }

    @Test
    fun `div and ratioTo to a precision reject a zero divisor and a non-terminating unlimited quotient`() {
        val one = Money(BigDecimal("1"), CurrencyCode.HUF)

        assertThatThrownBy { one.div(BigDecimal.ZERO, MathContext.DECIMAL64) }
            .isInstanceOf(PlatformException::class.java)
            .extracting { (it as PlatformException).errorType }
            .isEqualTo(MoneyError.DIVISION_BY_ZERO)
        assertThatThrownBy { one.ratioTo(Money.zero(CurrencyCode.HUF), MathContext.DECIMAL64) }
            .isInstanceOf(PlatformException::class.java)
        assertThatThrownBy { one.div(BigDecimal("3"), MathContext.UNLIMITED) }
            .isInstanceOf(ArithmeticException::class.java)
        assertThatThrownBy { one.ratioTo(Money(BigDecimal("1"), CurrencyCode.EUR), MathContext.DECIMAL64) }
            .isInstanceOf(CurrencyMismatchException::class.java)
    }
}
