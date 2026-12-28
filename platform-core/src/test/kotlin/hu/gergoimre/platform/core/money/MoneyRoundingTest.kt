package hu.gergoimre.platform.core.money

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.math.RoundingMode

class MoneyRoundingTest {
    private val huf = CurrencyCode.HUF
    private val thousand = BigDecimal("1000")

    private fun huf(amount: String) = Money(BigDecimal(amount), huf)

    @ParameterizedTest(name = "{0} HUF to whole forints with {1} is {2}")
    @CsvSource(
        "1234.50, HALF_UP, 1235",
        "1234.50, HALF_EVEN, 1234",
        "1235.50, HALF_EVEN, 1236",
        "1234.49, HALF_UP, 1234",
        "1234.99, DOWN, 1234",
        "-1234.50, HALF_UP, -1235",
        "-1234.50, HALF_EVEN, -1234",
        "-1234.99, DOWN, -1234",
        "-1234.01, FLOOR, -1235",
        "0.50, HALF_UP, 1",
        "-0.50, HALF_UP, -1",
    )
    fun `roundedTo whole units`(
        amount: String,
        rounding: RoundingMode,
        expected: String,
    ) {
        val rounded = huf(amount).roundedTo(0, rounding)

        assertThat(rounded).isEqualTo(huf(expected))
        assertThat(rounded.amount.scale()).isEqualTo(0)
    }

    @Test
    fun `roundedTo keeps the currency and uses the caller's scale, not the ISO minor unit`() {
        val rounded = Money(BigDecimal("19.9951"), CurrencyCode.USD).roundedTo(3, RoundingMode.HALF_UP)

        assertThat(rounded.amount).isEqualByComparingTo("19.995")
        assertThat(rounded.amount.scale()).isEqualTo(3)
        assertThat(rounded.currency).isEqualTo(CurrencyCode.USD)
    }

    @Test
    fun `roundedTo works for a currency with no minor unit`() {
        val rounded = Money(BigDecimal("1.23456"), CurrencyCode.XAU).roundedTo(2, RoundingMode.HALF_UP)

        assertThat(rounded).isEqualTo(Money(BigDecimal("1.23"), CurrencyCode.XAU))
    }

    @Test
    fun `roundedTo rejects a negative scale`() {
        assertThatThrownBy { huf("1500").roundedTo(-3, RoundingMode.HALF_UP) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("-3")
    }

    @ParameterizedTest(name = "{0} HUF to thousands with {1} is {2}")
    @CsvSource(
        "1499, HALF_UP, 1000",
        "1500, HALF_UP, 2000",
        "-1500, HALF_UP, -2000",
        "-1499, HALF_UP, -1000",
        "1500, HALF_EVEN, 2000",
        "2500, HALF_EVEN, 2000",
        "-2500, HALF_EVEN, -2000",
        "1999, DOWN, 1000",
        "-1999, DOWN, -1000",
        "499.99, HALF_UP, 0",
        "499.5, HALF_UP, 0",
        "-499.5, HALF_UP, 0",
        "500, HALF_UP, 1000",
        "-500, HALF_UP, -1000",
        "500, HALF_EVEN, 0",
        "-500, HALF_EVEN, 0",
        "-1500, HALF_EVEN, -2000",
        "1500, DOWN, 1000",
        "-1500, DOWN, -1000",
        "-1500, FLOOR, -2000",
        "-1500, CEILING, -1000",
        "1499.999, HALF_UP, 1000",
        "0, HALF_UP, 0",
    )
    fun `roundedToStep to thousands`(
        amount: String,
        rounding: RoundingMode,
        expected: String,
    ) {
        val rounded = huf(amount).roundedToStep(thousand, rounding)

        assertThat(rounded).isEqualTo(huf(expected))
        assertThat(rounded.currency).isEqualTo(huf)
    }

    @Test
    fun `roundedToStep to thousands agrees with BigDecimal rounding at scale -3 for every mode`() {
        val modes = RoundingMode.entries - RoundingMode.UNNECESSARY
        for (forints in -5_000..5_000 step 50) {
            for (fraction in listOf("0", "0.4", "0.5", "0.6")) {
                val amount = BigDecimal(forints).add(BigDecimal(fraction))
                for (mode in modes) {
                    val expected = amount.setScale(-3, mode).setScale(0)

                    val rounded = Money(amount, huf).roundedToStep(thousand, mode)

                    assertThat(rounded.amount).describedAs("%s with %s", amount, mode).isEqualTo(expected)
                }
            }
        }
    }

    @Test
    fun `roundedToStep has the step's scale and never a negative one`() {
        assertThat(huf("1500").roundedToStep(BigDecimal("1E+3"), RoundingMode.HALF_UP).amount.toString())
            .isEqualTo("2000")
        assertThat(huf("1.234").roundedToStep(BigDecimal("0.05"), RoundingMode.HALF_UP).amount.toString())
            .isEqualTo("1.25")
    }

    @Test
    fun `roundedToStep rejects a step that is not positive`() {
        assertThatThrownBy { huf("1500").roundedToStep(BigDecimal.ZERO, RoundingMode.HALF_UP) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { huf("1500").roundedToStep(BigDecimal("-1000"), RoundingMode.HALF_UP) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
