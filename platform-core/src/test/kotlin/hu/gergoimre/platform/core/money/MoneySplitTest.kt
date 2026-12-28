package hu.gergoimre.platform.core.money

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.math.BigDecimal

class MoneySplitTest {
    private fun huf(amount: String) = Money(BigDecimal(amount), CurrencyCode.HUF)

    private fun amounts(shares: List<Money>) = shares.map { it.amount.toPlainString() }

    @Test
    fun `the remainder goes to the first or the last share`() {
        assertThat(amounts(huf("100").split(3, 0, SplitRemainder.FIRST))).containsExactly("34", "33", "33")
        assertThat(amounts(huf("100").split(3, 0, SplitRemainder.LAST))).containsExactly("33", "33", "34")
    }

    @Test
    fun `spread hands out one smallest unit per share from the first`() {
        assertThat(amounts(huf("100").split(3, 2, SplitRemainder.SPREAD))).containsExactly("33.34", "33.33", "33.33")
        assertThat(amounts(huf("11").split(4, 0, SplitRemainder.SPREAD))).containsExactly("3", "3", "3", "2")
    }

    @Test
    fun `a negative amount splits into negative shares with a negative remainder`() {
        assertThat(amounts(huf("-100").split(3, 2, SplitRemainder.SPREAD)))
            .containsExactly("-33.34", "-33.33", "-33.33")
        assertThat(amounts(huf("-100").split(3, 0, SplitRemainder.LAST))).containsExactly("-33", "-33", "-34")
    }

    @Test
    fun `the share taking the rest keeps digits beyond the scale`() {
        val shares = huf("10.005").split(3, 2, SplitRemainder.LAST)

        assertThat(amounts(shares)).containsExactly("3.33", "3.33", "3.345")
    }

    @ParameterizedTest
    @EnumSource(SplitRemainder::class)
    fun `the shares always sum to the amount exactly, in its currency`(remainder: SplitRemainder) {
        for (amount in listOf("0", "1", "99.99", "-1234.56", "1000000.01")) {
            for (parts in 1..7) {
                val shares = huf(amount).split(parts, 2, remainder)

                assertThat(shares).hasSize(parts)
                assertThat(shares.sum(CurrencyCode.HUF)).isEqualTo(huf(amount))
            }
        }
    }

    @Test
    fun `one part is the whole amount`() {
        assertThat(huf("12.34").split(1, 0, SplitRemainder.FIRST)).containsExactly(huf("12.34"))
    }

    @Test
    fun `fewer than one part, a negative scale, or a spread finer than the scale is rejected`() {
        assertThatThrownBy { huf("1").split(0, 0, SplitRemainder.FIRST) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { huf("1").split(2, -1, SplitRemainder.FIRST) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { huf("10.005").split(3, 2, SplitRemainder.SPREAD) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Cannot spread 10.005 HUF")
    }
}
