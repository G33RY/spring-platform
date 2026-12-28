package hu.gergoimre.platform.core.money

import java.math.BigDecimal
import java.math.MathContext

/**
 * How many units of [to] [unit] units of [from] are worth: `ExchangeRate(EUR, HUF,
 * BigDecimal("391.25"))` means 1 EUR = 391.25 HUF, and `ExchangeRate(JPY, HUF,
 * BigDecimal("251.48"), unit = 100)` means 100 JPY = 251.48 HUF, the way a central bank
 * that quotes per 100 units publishes it. Used by [Money.convert], the only way to move
 * an amount between currencies.
 *
 * It carries no date or source. Where the rate came from (which publisher, which day)
 * is the consumer's record to keep next to it, in whatever shape its rules need.
 *
 * Equality compares the value of one unit, exactly: `391.25` equals `391.2500`, and
 * 100 JPY = 251.48 HUF equals 1 JPY = 2.5148 HUF.
 *
 * @throws IllegalArgumentException if [rate] is not positive, [unit] is less than 1, or
 *   [from] equals [to] and [rate] is not [unit].
 */
class ExchangeRate(
    val from: CurrencyCode,
    val to: CurrencyCode,
    val rate: BigDecimal,
    val unit: Int = 1,
) {
    init {
        require(rate.signum() > 0) { "Exchange rate must be positive, was $rate" }
        require(unit >= 1) { "Exchange rate unit must be at least 1, was $unit" }
        require(from != to || rate.compareTo(unit.toBigDecimal()) == 0) {
            "A ${from.code} to ${to.code} rate must be 1, was $rate per $unit"
        }
    }

    /**
     * How many units of [to] one unit of [from] is worth. Exact when [unit] is a power of
     * ten (1, 10, 100, ...); otherwise rounded to 34 significant digits
     * ([MathContext.DECIMAL128]).
     */
    val perUnit: BigDecimal get() = divideByUnit(rate)

    /** `amount * rate / unit`, with [perUnit]'s exactness; used by [Money.convert]. */
    internal fun convertAmount(amount: BigDecimal): BigDecimal = divideByUnit(amount * rate)

    private fun divideByUnit(value: BigDecimal): BigDecimal {
        val decimalShift = powerOfTenExponent(unit) ?: return value.divide(unit.toBigDecimal(), MathContext.DECIMAL128)
        return value.movePointLeft(decimalShift)
    }

    override fun equals(other: Any?): Boolean {
        if (other !is ExchangeRate) return false
        // rate / unit == other.rate / other.unit, compared without dividing.
        val sameValue = (rate * other.unit.toBigDecimal()).compareTo(other.rate * unit.toBigDecimal()) == 0
        return from == other.from && to == other.to && sameValue
    }

    // Equal rates have the same exact quotient, so the same correctly rounded perUnit.
    override fun hashCode(): Int {
        val currencies = from.hashCode() * PRIME + to.hashCode()
        return currencies * PRIME + perUnit.stripTrailingZeros().hashCode()
    }

    override fun toString(): String = "$unit ${from.code} = ${rate.toPlainString()} ${to.code}"

    private companion object {
        const val PRIME = 31
        const val TEN = 10

        /** `k` when [n] is `10^k`, else `null`. */
        fun powerOfTenExponent(n: Int): Int? {
            var rest = n
            var exponent = 0
            while (rest % TEN == 0) {
                rest /= TEN
                exponent++
            }
            return if (rest == 1) exponent else null
        }
    }
}
