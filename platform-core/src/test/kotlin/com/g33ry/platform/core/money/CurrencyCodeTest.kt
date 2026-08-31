package com.g33ry.platform.core.money

import com.g33ry.platform.core.error.PlatformException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.util.Currency

class CurrencyCodeTest {
    @ParameterizedTest
    @EnumSource(CurrencyCode::class)
    fun `numericCode and defaultFractionDigits match java-util-Currency for the same code`(currency: CurrencyCode) {
        val javaCurrency = Currency.getInstance(currency.code)
        val javaFractionDigits = javaCurrency.defaultFractionDigits.takeIf { it >= 0 }
        assertThat(currency.numericCode).isEqualTo(javaCurrency.numericCode)
        assertThat(currency.defaultFractionDigits).isEqualTo(javaFractionDigits)
        assertThat(currency.hasMinorUnit).isEqualTo(javaFractionDigits != null)
    }

    @ParameterizedTest
    @EnumSource(
        CurrencyCode::class,
        names = ["XBA", "XBB", "XBC", "XBD", "XDR", "XSU", "XUA"],
    )
    fun `fund codes have no minor unit`(currency: CurrencyCode) {
        assertThat(currency.defaultFractionDigits).isNull()
        assertThat(currency.hasMinorUnit).isFalse()
    }

    @ParameterizedTest
    @EnumSource(
        CurrencyCode::class,
        names = ["XBA", "XBB", "XBC", "XBD", "XDR", "XSU", "XUA"],
        mode = EnumSource.Mode.EXCLUDE,
    )
    fun `every other currency has a minor unit`(currency: CurrencyCode) {
        assertThat(currency.defaultFractionDigits).isNotNull()
        assertThat(currency.hasMinorUnit).isTrue()
    }

    @ParameterizedTest
    @EnumSource(CurrencyCode::class)
    fun `code matches the constant's own name`(currency: CurrencyCode) {
        assertThat(currency.code).isEqualTo(currency.name)
    }

    @ParameterizedTest
    @EnumSource(CurrencyCode::class)
    fun `toJavaCurrency round-trips through java-util-Currency`(currency: CurrencyCode) {
        assertThat(currency.toJavaCurrency()).isEqualTo(Currency.getInstance(currency.code))
    }

    @org.junit.jupiter.api.Test
    fun `of resolves a known code`() {
        assertThat(CurrencyCode.of("EUR")).isEqualTo(CurrencyCode.EUR)
    }

    @org.junit.jupiter.api.Test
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

    @org.junit.jupiter.api.Test
    fun `ofOrNull returns null for an unrecognised code instead of throwing`() {
        assertThat(CurrencyCode.ofOrNull("ZZZ")).isNull()
        assertThat(CurrencyCode.ofOrNull("USD")).isEqualTo(CurrencyCode.USD)
    }

    @org.junit.jupiter.api.Test
    fun `every ISO 4217 metal, testing and no-currency code is excluded`() {
        assertThat(CurrencyCode.ofOrNull("XAU")).isNull()
        assertThat(CurrencyCode.ofOrNull("XAG")).isNull()
        assertThat(CurrencyCode.ofOrNull("XPT")).isNull()
        assertThat(CurrencyCode.ofOrNull("XPD")).isNull()
        assertThat(CurrencyCode.ofOrNull("XTS")).isNull()
        assertThat(CurrencyCode.ofOrNull("XXX")).isNull()
    }

    @org.junit.jupiter.api.Test
    fun `covers every active ISO 4217 currency this enum claims to`() {
        assertThat(CurrencyCode.entries).hasSize(171)
    }
}
