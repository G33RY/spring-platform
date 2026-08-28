package com.g33ry.platform.core.money

import java.math.BigDecimal
import java.util.Currency

/**
 * A monetary amount tied to its currency. Arithmetic between two [Money] values
 * requires the same [currency] — see [CurrencyMismatchException] — because "add 10 USD
 * to 10 EUR" is not a number, it is a conversion decision this type refuses to make
 * silently.
 *
 * Equality and [compareTo] compare by numeric value (`BigDecimal.compareTo`, not
 * `equals`), so `Money.of("1.10", "USD") == Money.of("1.1", "USD")` — the classic
 * `BigDecimal.equals` scale trap does not leak into this type.
 */
class Money(
    val amount: BigDecimal,
    val currency: Currency,
) : Comparable<Money> {
    operator fun plus(other: Money): Money = combine(other) { a, b -> a + b }

    operator fun minus(other: Money): Money = combine(other) { a, b -> a - b }

    operator fun unaryMinus(): Money = Money(amount.negate(), currency)

    operator fun times(factor: BigDecimal): Money = Money(amount * factor, currency)

    operator fun times(factor: Int): Money = times(factor.toBigDecimal())

    override fun compareTo(other: Money): Int {
        requireSameCurrency(other)
        return amount.compareTo(other.amount)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is Money) return false
        return currency == other.currency && amount.compareTo(other.amount) == 0
    }

    override fun hashCode(): Int = currency.hashCode() * PRIME + amount.stripTrailingZeros().hashCode()

    override fun toString(): String = "$amount ${currency.currencyCode}"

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

        /** Parses a decimal string and an ISO 4217 currency code, e.g. `Money.of("19.99", "USD")`. */
        fun of(
            amount: String,
            currencyCode: String,
        ): Money = Money(BigDecimal(amount), Currency.getInstance(currencyCode))

        /** Zero in the given currency — a common starting point for a fold/reduce over a list of [Money]. */
        fun zero(currency: Currency): Money = Money(BigDecimal.ZERO, currency)
    }
}

/** Thrown when arithmetic is attempted between two [Money] values in different currencies. */
class CurrencyMismatchException(
    left: Currency,
    right: Currency,
) : IllegalArgumentException("Cannot combine ${left.currencyCode} and ${right.currencyCode}")
