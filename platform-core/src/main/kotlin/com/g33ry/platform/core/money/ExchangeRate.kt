package com.g33ry.platform.core.money

import java.math.BigDecimal

/**
 * How many units of [to] one unit of [from] is worth: `ExchangeRate(EUR, HUF,
 * BigDecimal("391.25"))` means 1 EUR = 391.25 HUF. Used by [Money.convert], the only
 * way to move an amount between currencies.
 *
 * It carries no date or source. Where the rate came from (which publisher, which day)
 * is the consumer's record to keep next to it, in whatever shape its rules need. A
 * rate quoted per 100 units (some central banks quote JPY that way) is divided by 100
 * before it goes in here.
 *
 * Equality compares [rate] by numeric value, like [Money]: `391.25` equals `391.2500`.
 *
 * @throws IllegalArgumentException if [rate] is not positive, or if [from] equals [to]
 *   and [rate] is not 1.
 */
class ExchangeRate(
    val from: CurrencyCode,
    val to: CurrencyCode,
    val rate: BigDecimal,
) {
    init {
        require(rate.signum() > 0) { "Exchange rate must be positive, was $rate" }
        require(from != to || rate.compareTo(BigDecimal.ONE) == 0) {
            "A ${from.code} to ${to.code} rate must be 1, was $rate"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (other !is ExchangeRate) return false
        return from == other.from && to == other.to && rate.compareTo(other.rate) == 0
    }

    override fun hashCode(): Int {
        val currencies = from.hashCode() * PRIME + to.hashCode()
        return currencies * PRIME + rate.stripTrailingZeros().hashCode()
    }

    override fun toString(): String = "1 ${from.code} = ${rate.toPlainString()} ${to.code}"

    private companion object {
        const val PRIME = 31
    }
}
