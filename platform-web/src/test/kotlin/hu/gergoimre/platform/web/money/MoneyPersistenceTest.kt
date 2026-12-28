package hu.gergoimre.platform.web.money

import hu.gergoimre.platform.core.money.CurrencyCode
import hu.gergoimre.platform.core.money.Money
import hu.gergoimre.platform.core.money.getMoney
import hu.gergoimre.platform.core.money.getMoneyOrNull
import hu.gergoimre.platform.core.money.setMoney
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.math.BigDecimal

/** The storage pattern docs/guides/money.md recommends, against a real Postgres. */
@Testcontainers
class MoneyPersistenceTest {
    private lateinit var jdbc: JdbcClient

    @BeforeEach
    fun createTable() {
        jdbc =
            JdbcClient.create(
                SimpleDriverDataSource(org.postgresql.Driver(), postgres.jdbcUrl, postgres.username, postgres.password),
            )
        jdbc.sql("DROP TABLE IF EXISTS invoice").update()
        jdbc
            .sql(
                """
                CREATE TABLE invoice (
                    id integer PRIMARY KEY,
                    total_amount numeric(19, 4) NOT NULL,
                    total_currency char(3) NOT NULL,
                    discount_amount numeric(19, 4),
                    discount_currency char(3)
                )
                """.trimIndent(),
            ).update()
    }

    @Test
    fun `JdbcClient named parameters and getMoney round-trip an amount exactly`() {
        val total = Money(BigDecimal("-1234567.8912"), CurrencyCode.HUF)

        jdbc
            .sql("INSERT INTO invoice (id, total_amount, total_currency) VALUES (1, :amount, :currency)")
            .param("amount", total.amount)
            .param("currency", total.currency.code)
            .update()
        val (read, discount) =
            jdbc
                .sql("SELECT * FROM invoice WHERE id = 1")
                .query { rs, _ ->
                    val read = rs.getMoney("total_amount", "total_currency")
                    read to rs.getMoneyOrNull("discount_amount", "discount_currency")
                }.single()

        assertThat(read).isEqualTo(total)
        assertThat(discount).isNull()
    }

    @Test
    fun `setMoney binds both columns of a PreparedStatement`() {
        val total = Money(BigDecimal("99.50"), CurrencyCode.EUR)

        postgres.createConnection("").use { connection ->
            connection.prepareStatement("INSERT INTO invoice (id, total_amount, total_currency) VALUES (2, ?, ?)").use {
                it.setMoney(1, 2, total)
                it.executeUpdate()
            }
        }
        val read =
            jdbc
                .sql("SELECT total_amount, total_currency FROM invoice WHERE id = 2")
                .query { rs, _ -> rs.getMoney("total_amount", "total_currency") }
                .single()

        assertThat(read).isEqualTo(total)
    }

    private companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
