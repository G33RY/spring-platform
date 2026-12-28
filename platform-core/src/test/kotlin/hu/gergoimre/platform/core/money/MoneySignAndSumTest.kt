package hu.gergoimre.platform.core.money

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MoneySignAndSumTest {
    private val huf = CurrencyCode.HUF
    private val eur = CurrencyCode.EUR

    private fun huf(amount: String) = Money(BigDecimal(amount), huf)

    @Test
    fun `sign predicates`() {
        assertThat(huf("0.00").isZero).isTrue()
        assertThat(huf("0.00").isPositive).isFalse()
        assertThat(huf("0.00").isNegative).isFalse()
        assertThat(huf("0.01").isPositive).isTrue()
        assertThat(huf("-0.01").isNegative).isTrue()
        assertThat(huf("-0.01").isZero).isFalse()
    }

    @Test
    fun `abs drops the sign and keeps the currency and scale`() {
        assertThat(huf("-12.50").abs().amount.toString()).isEqualTo("12.50")
        assertThat(huf("12.50").abs()).isEqualTo(huf("12.50"))
        assertThat(huf("-12.50").abs().currency).isEqualTo(huf)
    }

    @Test
    fun `sum adds every amount`() {
        val total = listOf(huf("100"), huf("-30.50"), huf("0.25")).sum(huf)

        assertThat(total).isEqualTo(huf("69.75"))
    }

    @Test
    fun `sum of nothing is zero in the given currency`() {
        val total = emptyList<Money>().sum(eur)

        assertThat(total).isEqualTo(Money.zero(eur))
        assertThat(total.currency).isEqualTo(eur)
    }

    @Test
    fun `sum with an element in another currency throws`() {
        assertThatThrownBy { listOf(huf("1"), Money(BigDecimal.ONE, eur)).sum(huf) }
            .isInstanceOf(CurrencyMismatchException::class.java)
    }

    @Test
    fun `sum in a currency none of the elements has throws`() {
        assertThatThrownBy { listOf(huf("1")).sum(eur) }.isInstanceOf(CurrencyMismatchException::class.java)
    }

    @Test
    fun `min and max work through compareTo`() {
        val amounts = listOf(huf("5"), huf("-7"), huf("3"))

        assertThat(amounts.max()).isEqualTo(huf("5"))
        assertThat(amounts.min()).isEqualTo(huf("-7"))
        assertThat(maxOf(huf("1"), huf("2"))).isEqualTo(huf("2"))
        assertThatThrownBy { val _ = minOf(huf("1"), Money(BigDecimal.ONE, eur)) }
            .isInstanceOf(CurrencyMismatchException::class.java)
    }
}
