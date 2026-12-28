package hu.gergoimre.platform.web.json

import hu.gergoimre.platform.core.money.CurrencyCode
import hu.gergoimre.platform.core.money.Money
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.exc.MismatchedInputException
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import tools.jackson.module.kotlin.readValue
import java.math.BigDecimal

class MoneyJacksonModuleTest {
    data class Invoice(
        val total: Money,
        val discount: Money?,
    )

    private val mapper =
        JsonMapper
            .builder()
            .addModule(KotlinModule.Builder().build())
            .addModule(MoneyJacksonModule())
            .build()

    @Test
    fun `writes the exact amount as a string and the currency code`() {
        val json = mapper.writeValueAsString(Money(BigDecimal("1234.50"), CurrencyCode.HUF))

        assertThat(json).isEqualTo("""{"amount":"1234.50","currency":"HUF"}""")
    }

    @Test
    fun `writes a large or tiny amount in plain notation`() {
        assertThat(mapper.writeValueAsString(Money(BigDecimal("1E+3"), CurrencyCode.HUF)))
            .isEqualTo("""{"amount":"1000","currency":"HUF"}""")
        assertThat(mapper.writeValueAsString(Money(BigDecimal("-0.0000001"), CurrencyCode.EUR)))
            .isEqualTo("""{"amount":"-0.0000001","currency":"EUR"}""")
    }

    @Test
    fun `round-trips Money inside a DTO, including a null one`() {
        val invoice = Invoice(Money(BigDecimal("-10.005"), CurrencyCode.EUR), null)

        val json = mapper.writeValueAsString(invoice)

        assertThat(json).isEqualTo("""{"total":{"amount":"-10.005","currency":"EUR"},"discount":null}""")
        assertThat(mapper.readValue<Invoice>(json)).isEqualTo(invoice)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"amount":10.5,"currency":"EUR"}""",
            """{"currency":"EUR"}""",
            """{"amount":"10.5"}""",
            """{"amount":"ten","currency":"EUR"}""",
            """{"amount":"10.5","currency":"ZZZ"}""",
            """{"amount":"10.5","currency":"eur"}""",
            """"10.5 EUR"""",
        ],
    )
    fun `rejects anything but the exact shape as an input mismatch`(money: String) {
        assertThatThrownBy { mapper.readValue<Invoice>("""{"total":$money}""") }
            .isInstanceOf(MismatchedInputException::class.java)
            .satisfies({
                assertThat((it as MismatchedInputException).path.map { ref -> ref.propertyName }).contains("total")
            })
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "123456789012345678.12345678",
            "-123456789012345678.12345678",
            "0",
            "-0.5",
            "10",
            "007.10",
        ],
    )
    fun `accepts a plain decimal with up to 18 digits before the point and 8 after`(amount: String) {
        val read = mapper.readValue<Invoice>("""{"total":{"amount":"$amount","currency":"EUR"}}""")

        assertThat(read.total.amount).isEqualTo(BigDecimal(amount))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "1e20000000",
            "1E3",
            "1234567890123456789",
            "0.123456789",
            "+10",
            ".5",
            "10.",
            " 10",
            "10 ",
            "1_000",
            "\u0661\u0660",
            "",
            "-",
        ],
    )
    fun `rejects any other amount text as an input mismatch naming the field`(amount: String) {
        assertThatThrownBy { mapper.readValue<Invoice>("""{"total":{"amount":"$amount","currency":"EUR"}}""") }
            .isInstanceOf(MismatchedInputException::class.java)
            .satisfies({
                assertThat((it as MismatchedInputException).path.map { ref -> ref.propertyName }).contains("total")
            })
    }
}
