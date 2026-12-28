package hu.gergoimre.platform.core.money

import hu.gergoimre.platform.core.error.PlatformException
import java.math.BigDecimal
import java.math.MathContext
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
 *
 * `Money` never rounds implicitly. Every rounding — [scaledToCurrency], [roundedTo],
 * [roundedToStep], [div], [ratioTo], [split] — is an explicit call. All but
 * [scaledToCurrency] and [scaledToCurrencyOrSelf] (which default to `HALF_EVEN`) take a
 * [RoundingMode] with no default, because the right rounding is a legal or business
 * rule the caller has to name.
 *
 * `min`/`max` need nothing extra: `minOf(a, b)`, `maxOf(a, b)` and `list.max()` use
 * [compareTo], so they throw [CurrencyMismatchException] across currencies.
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

    /** `true` when [amount] is zero at any scale (`0`, `0.00`). */
    val isZero: Boolean get() = amount.signum() == 0

    /** `true` when [amount] is greater than zero. */
    val isPositive: Boolean get() = amount.signum() > 0

    /** `true` when [amount] is less than zero. */
    val isNegative: Boolean get() = amount.signum() < 0

    /** `-1`, `0` or `1` as [amount] is negative, zero or positive. */
    val signum: Int get() = amount.signum()

    /** The same amount without its sign, in the same currency. */
    fun abs(): Money = if (isNegative) -this else this

    /**
     * Returns this amount if it is in [expected], so an entry point can state the currency
     * it works in: `fun assess(base: Money) { base.requireCurrency(HUF) ... }`.
     *
     * @throws CurrencyMismatchException if [currency] is not [expected].
     */
    fun requireCurrency(expected: CurrencyCode): Money {
        if (currency != expected) {
            throw CurrencyMismatchException(currency, expected, "Expected ${expected.code}, was ${currency.code}")
        }
        return this
    }

    /**
     * Whether [amount] has more significant fraction digits than [currency]'s ISO 4217
     * minor unit: `10.005 EUR` does, `10.50 EUR` and `10.500 EUR` do not.
     *
     * @throws PlatformException with [MoneyError.NO_MINOR_UNIT] if [currency] has no
     *   defined minor unit.
     */
    fun hasMoreDecimalsThanCurrency(): Boolean = significantScale() > minorUnitDigits()

    /**
     * [amount] at exactly [scale] fraction digits, padded with zeros, for a format that
     * demands a fixed scale (`1234.5` at scale 2 is `1234.50`). Never rounds.
     *
     * @throws IllegalArgumentException if [amount] has more than [scale] significant
     *   fraction digits, or [scale] is negative.
     */
    fun amountExact(scale: Int): BigDecimal {
        requireScale(scale)
        require(significantScale() <= scale) { "$this has more than $scale fraction digits" }
        return amount.setScale(scale, RoundingMode.UNNECESSARY)
    }

    /**
     * How many [step]s [amount] is, as a whole number: `25000 HUF` in thousands
     * (`amountInUnitsOf(BigDecimal("1000"))`) is `25`. Never rounds; round first with
     * [roundedToStep] if the amount may not be a multiple. [Money.ofUnits] is the inverse.
     *
     * @throws IllegalArgumentException if [step] is not positive or [amount] is not a
     *   whole multiple of it.
     */
    fun amountInUnitsOf(step: BigDecimal): BigDecimal {
        require(step.signum() > 0) { "Unit step must be positive, was $step" }
        require(amount.remainder(step).signum() == 0) { "$this is not a whole multiple of $step" }
        return amount.divide(step, 0, RoundingMode.UNNECESSARY)
    }

    /**
     * Divides [amount] by [divisor], rounding the quotient to [scale] fraction digits with
     * [rounding]. For example, the VAT contained in a 27% gross amount is
     * `(gross * 27).div(127, 0, RoundingMode.HALF_UP)`.
     *
     * @throws PlatformException with [MoneyError.DIVISION_BY_ZERO] if [divisor] is zero.
     * @throws IllegalArgumentException if [scale] is negative.
     */
    fun div(
        divisor: BigDecimal,
        scale: Int,
        rounding: RoundingMode,
    ): Money = Money(divide(amount, divisor, scale, rounding), currency)

    /** [div] with an `Int` divisor. */
    fun div(
        divisor: Int,
        scale: Int,
        rounding: RoundingMode,
    ): Money = div(divisor.toBigDecimal(), scale, rounding)

    /** [div] with a `Long` divisor, such as a day count from `ChronoUnit.DAYS.between`. */
    fun div(
        divisor: Long,
        scale: Int,
        rounding: RoundingMode,
    ): Money = div(divisor.toBigDecimal(), scale, rounding)

    /**
     * Divides [amount] by [divisor] to [mathContext]'s precision (significant digits, not
     * fraction digits), for an intermediate result that is rounded again later:
     * `yearly.div(BigDecimal(365), MathContext.DECIMAL64)`.
     *
     * @throws PlatformException with [MoneyError.DIVISION_BY_ZERO] if [divisor] is zero.
     * @throws ArithmeticException if [mathContext] is [MathContext.UNLIMITED] and the
     *   quotient does not terminate.
     */
    fun div(
        divisor: BigDecimal,
        mathContext: MathContext,
    ): Money = Money(divide(amount, divisor, mathContext), currency)

    /**
     * Splits this amount into [parts] shares that sum to it exactly. Every share starts as
     * the amount divided by [parts], truncated toward zero at [scale] fraction digits;
     * [remainder] says where the rest goes. The rest has the amount's sign, so a negative
     * amount splits into negative shares the same way.
     *
     * `Money(BigDecimal("100"), HUF).split(3, 0, SplitRemainder.FIRST)` is 34, 33, 33;
     * `split(3, 2, SplitRemainder.SPREAD)` is 33.34, 33.33, 33.33. With [SplitRemainder.FIRST]
     * or [SplitRemainder.LAST], the share that takes the rest keeps any digits beyond
     * [scale] the amount has.
     *
     * @throws IllegalArgumentException if [parts] is less than 1, [scale] is negative, or
     *   [remainder] is [SplitRemainder.SPREAD] and the amount has more than [scale]
     *   fraction digits.
     */
    fun split(
        parts: Int,
        scale: Int,
        remainder: SplitRemainder,
    ): List<Money> {
        require(parts >= 1) { "Cannot split into $parts parts" }
        requireScale(scale)
        val base = amount.divide(parts.toBigDecimal(), scale, RoundingMode.DOWN)
        val rest = amount - base * parts.toBigDecimal()
        val shares = MutableList(parts) { base }
        when (remainder) {
            SplitRemainder.FIRST -> {
                shares[0] += rest
            }

            SplitRemainder.LAST -> {
                shares[parts - 1] += rest
            }

            SplitRemainder.SPREAD -> {
                require(amount.stripTrailingZeros().scale() <= scale) {
                    "Cannot spread $this over shares with $scale fraction digits"
                }
                val unit = BigDecimal.ONE.movePointLeft(scale).multiply(amount.signum().toBigDecimal())
                val sharesWithExtra = if (rest.signum() == 0) 0 else rest.divide(unit).intValueExact()
                for (index in 0 until sharesWithExtra) shares[index] += unit
            }
        }
        return shares.map { Money(it, currency) }
    }

    /**
     * This amount as a fraction of [other], as a plain number rounded to [scale] fraction
     * digits with [rounding] — for example the deductible share in a proportional VAT
     * deduction: `taxableTurnover.ratioTo(totalTurnover, 4, RoundingMode.HALF_UP)`.
     *
     * @throws CurrencyMismatchException if [other] has a different currency.
     * @throws PlatformException with [MoneyError.DIVISION_BY_ZERO] if [other] is zero.
     * @throws IllegalArgumentException if [scale] is negative.
     */
    fun ratioTo(
        other: Money,
        scale: Int,
        rounding: RoundingMode,
    ): BigDecimal {
        requireSameCurrency(other)
        return divide(amount, other.amount, scale, rounding)
    }

    /**
     * [ratioTo] to [mathContext]'s precision (significant digits) rather than a fixed
     * number of fraction digits.
     *
     * @throws CurrencyMismatchException if [other] has a different currency.
     * @throws PlatformException with [MoneyError.DIVISION_BY_ZERO] if [other] is zero.
     * @throws ArithmeticException if [mathContext] is [MathContext.UNLIMITED] and the
     *   ratio does not terminate.
     */
    fun ratioTo(
        other: Money,
        mathContext: MathContext,
    ): BigDecimal {
        requireSameCurrency(other)
        return divide(amount, other.amount, mathContext)
    }

    /**
     * Rounds [amount] to [scale] fraction digits with [rounding]: `0` gives whole units,
     * `2` gives hundredths. Unlike [scaledToCurrency], the scale is whatever the caller's
     * rule says, not the currency's ISO 4217 minor unit — Hungarian payable amounts are
     * whole forints although HUF has 2 ISO fraction digits:
     * `total.roundedTo(0, RoundingMode.HALF_UP)`.
     *
     * @throws IllegalArgumentException if [scale] is negative; use [roundedToStep] to
     *   round to tens, hundreds or thousands.
     */
    fun roundedTo(
        scale: Int,
        rounding: RoundingMode,
    ): Money {
        requireScale(scale)
        return Money(amount.setScale(scale, rounding), currency)
    }

    /**
     * Rounds [amount] to a multiple of [step] with [rounding]; the result stays in
     * [currency]'s units. `roundedToStep(BigDecimal("1000"), RoundingMode.HALF_UP)` turns
     * 1 500 HUF into 2 000 HUF; a step of `0.05` rounds to five hundredths. The result
     * has [step]'s scale (never a negative one), so `1000` gives whole units.
     *
     * @throws IllegalArgumentException if [step] is not positive.
     */
    fun roundedToStep(
        step: BigDecimal,
        rounding: RoundingMode,
    ): Money {
        require(step.signum() > 0) { "Rounding step must be positive, was $step" }
        val multiple = amount.divide(step, 0, rounding).multiply(step)
        return Money(if (multiple.scale() < 0) multiple.setScale(0) else multiple, currency)
    }

    /**
     * Converts this amount into [rate]'s target currency: `amount * rate.rate / rate.unit`,
     * in `rate.to`. Nothing is rounded — round the result explicitly with [roundedTo] or
     * [scaledToCurrency] where your rule says to. The result is exact unless `rate.unit` is
     * not a power of ten (see [ExchangeRate.perUnit]).
     *
     * @throws CurrencyMismatchException if `rate.from` is not this amount's [currency].
     */
    fun convert(rate: ExchangeRate): Money {
        if (rate.from != currency) {
            throw CurrencyMismatchException(
                currency,
                rate.from,
                "Cannot convert ${currency.code} with a ${rate.from.code} to ${rate.to.code} rate",
            )
        }
        return Money(rate.convertAmount(amount), rate.to)
    }

    /**
     * Scales [amount] to [currency]'s ISO 4217 minor unit
     * ([CurrencyCode.defaultFractionDigits]) using [rounding] (default `HALF_EVEN`, aka
     * banker's rounding). The minor unit is a
     * presentation and storage convention, not a legal rounding rule: HUF has 2 ISO
     * fraction digits, yet Hungarian payable amounts are whole forints. Where a rule names
     * the unit, use [roundedTo] or [roundedToStep].
     *
     * @throws PlatformException with [MoneyError.NO_MINOR_UNIT] if [currency] has no
     *   defined minor unit ([CurrencyCode.hasMinorUnit] is `false`, e.g. `XDR`) — there
     *   is no correct scale to round to. Use [scaledToCurrencyOrSelf] to pass such a
     *   value through unchanged instead.
     */
    fun scaledToCurrency(rounding: RoundingMode = RoundingMode.HALF_EVEN): Money =
        Money(amount.setScale(minorUnitDigits(), rounding), currency)

    /**
     * Like [scaledToCurrency], but returns `this` unchanged when [currency] has no
     * defined minor unit instead of throwing — for callers handling mixed currencies
     * that don't want to special-case no-minor-unit currencies themselves.
     */
    fun scaledToCurrencyOrSelf(rounding: RoundingMode = RoundingMode.HALF_EVEN): Money {
        if (!currency.hasMinorUnit) return this
        return scaledToCurrency(rounding)
    }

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

    private fun divide(
        dividend: BigDecimal,
        divisor: BigDecimal,
        scale: Int,
        rounding: RoundingMode,
    ): BigDecimal {
        requireScale(scale)
        requireNonZero(divisor)
        return dividend.divide(divisor, scale, rounding)
    }

    private fun divide(
        dividend: BigDecimal,
        divisor: BigDecimal,
        mathContext: MathContext,
    ): BigDecimal {
        requireNonZero(divisor)
        return dividend.divide(divisor, mathContext)
    }

    private fun requireNonZero(divisor: BigDecimal) {
        if (divisor.signum() == 0) {
            throw PlatformException(MoneyError.DIVISION_BY_ZERO, properties = mapOf("currency" to currency.code))
        }
    }

    private fun minorUnitDigits(): Int =
        currency.defaultFractionDigits
            ?: throw PlatformException(MoneyError.NO_MINOR_UNIT, properties = mapOf("currency" to currency.code))

    // Fraction digits without trailing zeros; negative for a multiple of ten, which is fine
    // for every "at most N digits" comparison here.
    private fun significantScale(): Int = amount.stripTrailingZeros().scale()

    private fun requireScale(scale: Int) {
        require(scale >= 0) { "Scale must not be negative, was $scale" }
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
         * @throws hu.gergoimre.platform.core.error.PlatformException with
         *   [MoneyError.UNKNOWN_CURRENCY] if [currencyCode] is not recognised.
         */
        fun of(
            amount: String,
            currencyCode: String,
        ): Money = Money(BigDecimal(amount), CurrencyCode.of(currencyCode))

        /**
         * [units] [step]s in [currency], the inverse of [amountInUnitsOf]: a return line of
         * `25` thousand forints is `Money.ofUnits(BigDecimal("25"), BigDecimal("1000"), HUF)`.
         *
         * @throws IllegalArgumentException if [step] is not positive.
         */
        fun ofUnits(
            units: BigDecimal,
            step: BigDecimal,
            currency: CurrencyCode,
        ): Money {
            require(step.signum() > 0) { "Unit step must be positive, was $step" }
            val amount = units * step
            return Money(if (amount.scale() < 0) amount.setScale(0) else amount, currency)
        }

        /** Zero in the given currency — a common starting point for a fold/reduce over a list of [Money]. */
        fun zero(currency: CurrencyCode): Money = Money(BigDecimal.ZERO, currency)
    }
}

/**
 * Sums these amounts in [currency]; an empty collection gives [Money.zero] of [currency].
 *
 * @throws CurrencyMismatchException if any element is in a different currency.
 */
fun Iterable<Money>.sum(currency: CurrencyCode): Money = fold(Money.zero(currency)) { total, money -> total + money }

/**
 * Thrown when two [Money] values in different currencies are combined or compared, or
 * when [Money.convert] gets a rate whose source currency is not the amount's. [left] is
 * the currency of the receiving [Money]; [right] is the other one.
 */
class CurrencyMismatchException(
    val left: CurrencyCode,
    val right: CurrencyCode,
    message: String = "Cannot combine ${left.code} and ${right.code}",
) : IllegalArgumentException(message)
