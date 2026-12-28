package hu.gergoimre.platform.core.money

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.sql.PreparedStatement
import java.sql.ResultSet

class MoneyJdbcTest {
    private fun row(
        amount: BigDecimal?,
        currency: String?,
    ): ResultSet =
        mockk {
            every { getBigDecimal("amount") } returns amount
            every { getString("currency") } returns currency
        }

    @Test
    fun `setMoney binds the exact amount and the currency code`() {
        val statement = mockk<PreparedStatement>(relaxed = true)

        statement.setMoney(1, 2, Money(BigDecimal("1234.50"), CurrencyCode.HUF))

        verify { statement.setBigDecimal(1, BigDecimal("1234.50")) }
        verify { statement.setString(2, "HUF") }
    }

    @Test
    fun `getMoney reads the amount and resolves the currency`() {
        val money = row(BigDecimal("1234.5000"), "HUF").getMoney("amount", "currency")

        assertThat(money).isEqualTo(Money(BigDecimal("1234.50"), CurrencyCode.HUF))
    }

    @Test
    fun `getMoney throws naming the columns when they are NULL`() {
        assertThatThrownBy { row(null, null).getMoney("amount", "currency") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("amount")
            .hasMessageContaining("currency")
    }

    @Test
    fun `getMoneyOrNull returns null when both columns are NULL`() {
        assertThat(row(null, null).getMoneyOrNull("amount", "currency")).isNull()
    }

    @Test
    fun `half a money value is an inconsistent row`() {
        assertThatThrownBy { row(BigDecimal.ONE, null).getMoneyOrNull("amount", "currency") }
            .isInstanceOf(IllegalStateException::class.java)
        assertThatThrownBy { row(null, "HUF").getMoneyOrNull("amount", "currency") }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `an unknown stored currency is a data error, not a client error`() {
        assertThatThrownBy { row(BigDecimal.ONE, "ZZZ").getMoney("amount", "currency") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("ZZZ")
    }

    @Test
    fun `a column with a fixed currency reads with that currency, and NULL as null`() {
        val row: ResultSet = mockk { every { getBigDecimal("net_huf") } returns BigDecimal("1000") }
        val empty: ResultSet = mockk { every { getBigDecimal("net_huf") } returns null }

        assertThat(row.getMoney("net_huf", CurrencyCode.HUF)).isEqualTo(Money(BigDecimal("1000"), CurrencyCode.HUF))
        assertThat(empty.getMoneyOrNull("net_huf", CurrencyCode.HUF)).isNull()
        assertThatThrownBy { empty.getMoney("net_huf", CurrencyCode.HUF) }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("net_huf")
    }
}
