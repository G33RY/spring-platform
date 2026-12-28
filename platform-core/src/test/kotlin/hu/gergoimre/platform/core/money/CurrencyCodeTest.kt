package hu.gergoimre.platform.core.money

import hu.gergoimre.platform.core.error.PlatformException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.Currency

private val NO_ISO_NUMERIC = listOf("CMD", "CNH", "GGP", "IMP", "JEP")
private val NO_MINOR_UNIT = listOf("CMD", "CNH", "GGP", "IMP", "JEP", "XAG", "XAU", "XDR", "XPD", "XPT")
private val RETIRED =
    listOf(
        "BOV",
        "CHE",
        "CHW",
        "CLF",
        "COU",
        "MXV",
        "USN",
        "UYI",
        "VED",
        "XAD",
        "XBA",
        "XBB",
        "XBC",
        "XBD",
        "XSU",
        "XUA",
        "XTS",
        "XXX",
        "ZZZ",
    )

class CurrencyCodeTest {
    @ParameterizedTest
    @EnumSource(CurrencyCode::class, names = ["CMD", "CNH", "GGP", "IMP", "JEP"], mode = EnumSource.Mode.EXCLUDE)
    fun `ISO numeric code and minor unit agree with java-util-Currency`(currency: CurrencyCode) {
        val javaCurrency = Currency.getAvailableCurrencies().firstOrNull { it.currencyCode == currency.code }
        assumeTrue(javaCurrency != null)
        assertThat(currency.numericCode).isEqualTo(javaCurrency!!.numericCode)
        assertThat(currency.defaultFractionDigits).isEqualTo(javaCurrency.defaultFractionDigits.takeIf { it >= 0 })
    }

    @ParameterizedTest
    @EnumSource(CurrencyCode::class, names = ["CMD", "CNH", "GGP", "IMP", "JEP"])
    fun `non-ISO codes have no numeric code`(currency: CurrencyCode) {
        assertThat(currency.numericCode).isNull()
    }

    @ParameterizedTest
    @EnumSource(CurrencyCode::class, names = ["CMD", "CNH", "GGP", "IMP", "JEP", "XAG", "XAU", "XDR", "XPD", "XPT"])
    fun `codes without an ISO minor unit have no defaultFractionDigits`(currency: CurrencyCode) {
        assertThat(currency.defaultFractionDigits).isNull()
        assertThat(currency.hasMinorUnit).isFalse()
    }

    @ParameterizedTest
    @EnumSource(
        CurrencyCode::class,
        names = ["CMD", "CNH", "GGP", "IMP", "JEP", "XAG", "XAU", "XDR", "XPD", "XPT"],
        mode = EnumSource.Mode.EXCLUDE,
    )
    fun `every other currency has a minor unit`(currency: CurrencyCode) {
        assertThat(currency.defaultFractionDigits).isNotNull()
        assertThat(currency.hasMinorUnit).isTrue()
    }

    @Test
    fun `HUF displays with 0 digits while its ISO minor unit stays 2`() {
        assertThat(CurrencyCode.HUF.defaultFractionDigits).isEqualTo(2)
        assertThat(CurrencyCode.HUF.displayFractionDigits).isZero()
        assertThat(CurrencyCode.EUR.displayFractionDigits).isEqualTo(2)
    }

    @Test
    fun `symbol position follows the European issuer rule`() {
        assertThat(CurrencyCode.EUR.symbolPosition).isEqualTo(SymbolPosition.AFTER)
        assertThat(CurrencyCode.HUF.symbolPosition).isEqualTo(SymbolPosition.AFTER)
        assertThat(CurrencyCode.USD.symbolPosition).isEqualTo(SymbolPosition.BEFORE)
        assertThat(CurrencyCode.GBP.symbolPosition).isEqualTo(SymbolPosition.BEFORE)
        assertThat(CurrencyCode.CHF.symbolPosition).isEqualTo(SymbolPosition.BEFORE)
    }

    @ParameterizedTest
    @EnumSource(CurrencyCode::class)
    fun `every currency has a symbol and display name`(currency: CurrencyCode) {
        assertThat(currency.symbol).isNotBlank()
        assertThat(currency.displayName).isNotBlank()
    }

    @ParameterizedTest
    @EnumSource(CurrencyCode::class)
    fun `code matches the constant's own name`(currency: CurrencyCode) {
        assertThat(currency.code).isEqualTo(currency.name)
    }

    @Test
    fun `of resolves a known code`() {
        assertThat(CurrencyCode.of("EUR")).isEqualTo(CurrencyCode.EUR)
    }

    @Test
    fun `of throws a PlatformException with money-unknown_currency for an unrecognised code`() {
        assertThatThrownBy { CurrencyCode.of("ZZZ") }
            .isInstanceOf(PlatformException::class.java)
            .satisfies({ e ->
                val ex = e as PlatformException
                assertThat(ex.errorType.code).isEqualTo("money.unknown_currency")
                assertThat(ex.errorType.status).isEqualTo(400)
                assertThat(ex.properties["invalidCurrency"]).isEqualTo("ZZZ")
            })
    }

    @Test
    fun `ofOrNull returns null for an unrecognised code instead of throwing`() {
        assertThat(CurrencyCode.ofOrNull("ZZZ")).isNull()
        assertThat(CurrencyCode.ofOrNull("USD")).isEqualTo(CurrencyCode.USD)
    }

    @Test
    fun `resolves the codes Frankfurter serves that were previously missing`() {
        for (code in listOf("ANG", "CMD", "CNH", "GGP", "IMP", "JEP", "XAG", "XAU", "XPD", "XPT")) {
            assertThat(CurrencyCode.ofOrNull(code)).isNotNull()
        }
    }

    @Test
    fun `retired codes and the no-currency placeholder are excluded`() {
        for (code in RETIRED) {
            assertThat(CurrencyCode.ofOrNull(code)).isNull()
        }
    }

    @Test
    fun `covers exactly the currencies Frankfurter v2 serves`() {
        assertThat(CurrencyCode.entries).hasSize(165)
        assertThat(CurrencyCode.entries.filter { it.numericCode == null }.map { it.name })
            .containsExactlyInAnyOrderElementsOf(NO_ISO_NUMERIC)
        assertThat(CurrencyCode.entries.filter { !it.hasMinorUnit }.map { it.name })
            .containsExactlyInAnyOrderElementsOf(NO_MINOR_UNIT)
    }
}
