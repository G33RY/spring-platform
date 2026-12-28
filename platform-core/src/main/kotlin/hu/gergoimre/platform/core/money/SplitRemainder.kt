package hu.gergoimre.platform.core.money

/**
 * Where [Money.split] puts what is left after every share got the same truncated
 * amount. The choice is the caller's rule (which instalment absorbs the rounding), so
 * `split` has no default.
 */
enum class SplitRemainder {
    /** The whole remainder goes to the first share. */
    FIRST,

    /** The whole remainder goes to the last share. */
    LAST,

    /**
     * One smallest unit at the split's scale (`0.01` at scale 2) to each share from the
     * first, until the remainder is used up, so no two shares differ by more than that
     * unit. Needs an amount with no more fraction digits than the scale.
     */
    SPREAD,
}
