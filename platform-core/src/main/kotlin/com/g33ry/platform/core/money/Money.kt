package com.g33ry.platform.core.money

import com.g33ry.platform.core.error.PlatformException
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * A monetary amount tied to its currency. Arithmetic between two [Money] values
 * requires the same [currency] — see [CurrencyMismatchException] — because "add 10 USD
 * to 10 EUR" is not a number, it is a conversion decision this type refuses to make
 * silently.
 *
 * Equality and [compareTo] compare by numeric value (`BigDecimal.compareTo`, not
 * `equals`), so `Money(BigDecimal("1.10"), CurrencyCode.USD) == Money(BigDecimal("1.1"),
 * CurrencyCode.USD)` — the classic `BigDecimal.equals` scale trap does not leak into
 * this type.
 */
class Money(
    val amount: BigDecimal,
    val currency: CurrencyCode,
) : Comparable<Money> {
    operator fun plus(other: Money): Money = combine(other) { a, b -> a + b }

    operator fun minus(other: Money): Money = combine(other) { a, b -> a - b }

    operator fun unaryMinus(): Money = Money(amount.negate(), currency)

    operator fun times(factor: BigDecimal): Money = Money(amount * factor, currency)

    operator fun times(factor: Int): Money = times(factor.toBigDecimal())

    /**
     * Scales [amount] to [currency]'s [CurrencyCode.defaultFractionDigits] using
     * [rounding] (default `HALF_EVEN`, aka banker's rounding). `Money` never rounds
     * implicitly — every other operation on this type preserves whatever scale the
     * `BigDecimal` arithmetic naturally produces; call this explicitly at the point in
     * your domain where a monetary amount needs to become presentable/storable.
     *
     * @throws PlatformException with [MoneyError.NO_MINOR_UNIT] if [currency] has no
     *   defined minor unit ([CurrencyCode.hasMinorUnit] is `false`, e.g. `XDR`) — there
     *   is no correct scale to round to. Use [scaledToCurrencyOrSelf] to pass such a
     *   value through unchanged instead.
     */
    fun scaledToCurrency(rounding: RoundingMode = RoundingMode.HALF_EVEN): Money {
        val digits =
            currency.defaultFractionDigits ?: throw PlatformException(
                MoneyError.NO_MINOR_UNIT,
                properties = mapOf("currency" to currency.code),
            )
        return Money(amount.setScale(digits, rounding), currency)
    }

    /**
     * Like [scaledToCurrency], but returns `this` unchanged when [currency] has no
     * defined minor unit instead of throwing — for callers handling mixed currencies
     * that don't want to special-case no-minor-unit currencies themselves.
     */
    fun scaledToCurrencyOrSelf(rounding: RoundingMode = RoundingMode.HALF_EVEN): Money =
        if (currency.hasMinorUnit) scaledToCurrency(rounding) else this

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return amount.compareTo(other.amount)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is Money) return false
        return currency == other.currency && amount.compareTo(other.amount) == 0
    }

    override fun hashCode(): Int = currency.hashCode() * PRIME + amount.stripTrailingZeros().hashCode()

    override fun toString(): String = "$amount ${currency.code}"

    private inline fun combine(
        other: Money,
        op: (BigDecimal, BigDecimal) -> BigDecimal,
    ): Money {
        requireSameCurrency(other)
        return Money(op(amount, other.amount), currency)
    }

    private fun requireSameCurrency(other: Money) {
        if (currency != other.currency) throw CurrencyMismatchException(currency, other.currency)
    }

    companion object {
        private const val PRIME = 31

        /**
         * Pairs an already-typed [BigDecimal] with [currency] — equivalent to the primary
         * constructor, provided so `Money.of(...)` reads as the one entry point regardless of
         * whether the amount started life as a `BigDecimal` or as text.
         */
        fun of(
            amount: BigDecimal,
            currency: CurrencyCode,
        ): Money = Money(amount, currency)

        /**
         * Parses a decimal string with the given currency, e.g. `Money.of("19.99", CurrencyCode.USD)`.
         * Reach for this only at a boundary where the amount genuinely starts life as text (a
         * request body, a config value, a CSV import) — everywhere else in the domain, construct
         * `Money` directly from a `BigDecimal`.
         */
        fun of(
            amount: String,
            currency: CurrencyCode,
        ): Money = Money(BigDecimal(amount), currency)

        /**
         * Parses a decimal amount string and an ISO 4217 currency code string, e.g.
         * `Money.of("19.99", "USD")`. The currency string is resolved through [CurrencyCode.of]
         * once, here — everywhere else in the domain works with the validated [CurrencyCode]
         * enum. Like the other `String`-amount overload, reach for this only at a boundary
         * where both the amount and the currency genuinely start life as text.
         *
         * @throws com.g33ry.platform.core.error.PlatformException with
         *   [MoneyError.UNKNOWN_CURRENCY] if [currencyCode] is not recognised.
         */
        fun of(
            amount: String,
            currencyCode: String,
        ): Money = Money(BigDecimal(amount), CurrencyCode.of(currencyCode))

        /** Zero in the given currency — a common starting point for a fold/reduce over a list of [Money]. */
        fun zero(currency: CurrencyCode): Money = Money(BigDecimal.ZERO, currency)
    }
}

/** Thrown when arithmetic is attempted between two [Money] values in different currencies. */
class CurrencyMismatchException(
    left: CurrencyCode,
    right: CurrencyCode,
) : IllegalArgumentException("Cannot combine ${left.code} and ${right.code}")
