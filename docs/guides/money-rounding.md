# Round, divide and split

Module: `platform-core` (`hu.gergoimre.platform.core.money`).

`Money` never rounds on its own, so the rounding rule of your domain is always visible in
your code. On this page you'll round to a currency's minor unit or to a legal unit,
divide, take ratios, and split an amount into shares that add back up exactly.

## Minor units and rounding

`defaultFractionDigits` is the currency's minor-unit count from ISO 4217 — how many
decimal places a normally-presented amount has. `scaledToCurrency` scales a `Money`'s
amount to that count, with `HALF_EVEN` unless you name another mode:

```kotlin
Money(BigDecimal("19.995"), CurrencyCode.USD).scaledToCurrency()                 // 20.00 USD (HALF_EVEN)
Money(BigDecimal("19.995"), CurrencyCode.USD).scaledToCurrency(RoundingMode.DOWN) // 19.99 USD
Money(BigDecimal("125"), CurrencyCode.JPY).scaledToCurrency()                    // 125 JPY (0 fraction digits)
```

> [!IMPORTANT]
> The ISO minor unit is a presentation and storage convention, **not a legal rounding
> rule**. HUF has 2 ISO fraction digits, but a Hungarian payable amount is whole forints
> and a tax return rounds to thousands. When a rule says how to round, use `roundedTo` or
> `roundedToStep` with an explicit mode (see [Rounding to a legal unit](#rounding-to-a-legal-unit)).

A project that wants every call to name its mode can forbid the no-argument
`scaledToCurrency()`/`scaledToCurrencyOrSelf()` with a lint rule of its own.

**`Money` never rounds implicitly.** Every arithmetic operation (`plus`, `minus`,
`times`, `unaryMinus`, `convert`) preserves whatever scale `BigDecimal` arithmetic
naturally produces. Round yourself, at the point in your domain where a rule says an
amount is rounded (e.g. right before writing it to a `numeric(19,4)` column, or right
before rendering it to a customer).

### Currencies with no minor unit

Some currencies have no defined minor unit: `XDR`, the precious metals (`XAG`, `XAU`,
`XPD`, `XPT`), and the non-ISO codes (`CMD`, `CNH`, `GGP`, `IMP`, `JEP`). Their
`defaultFractionDigits` is `null` (`hasMinorUnit` is `false`).

There is no correct scale to round such an amount to, so `scaledToCurrency` **throws**
`PlatformException(MoneyError.NO_MINOR_UNIT)` (`money.no_minor_unit`, 500 — it's a
programming error, not bad input) rather than silently producing a wrong value.

If you're processing mixed currencies and want amounts in no-minor-unit currencies
passed through unchanged, use `scaledToCurrencyOrSelf(rounding)` — it returns `this`
when `hasMinorUnit` is `false` and delegates to `scaledToCurrency` otherwise.

## Rounding to a legal unit

The ISO minor unit is not always the unit a rule rounds to. HUF has 2 ISO fraction
digits, but a Hungarian payable amount is rounded to whole forints and the VAT return's
main sheet to thousands of forints. Two methods round to whatever the rule says. Neither
has a default rounding mode: the caller names it, because the mode is part of the rule.

```kotlin
val total = Money(BigDecimal("1234.50"), CurrencyCode.HUF)

total.roundedTo(0, RoundingMode.HALF_UP)       // 1235 HUF (whole forints)
total.roundedTo(0, RoundingMode.DOWN)          // 1234 HUF (truncated)

val vat = Money(BigDecimal("1500"), CurrencyCode.HUF)
vat.roundedToStep(BigDecimal("1000"), RoundingMode.HALF_UP)   // 2000 HUF, still in forints
Money(BigDecimal("1499"), CurrencyCode.HUF)
    .roundedToStep(BigDecimal("1000"), RoundingMode.HALF_UP)  // 1000 HUF
Money(BigDecimal("-1500"), CurrencyCode.HUF)
    .roundedToStep(BigDecimal("1000"), RoundingMode.HALF_UP)  // -2000 HUF (HALF_UP rounds away from zero)
```

- `roundedTo(scale, rounding)` sets the number of fraction digits; `0` is whole units.
  It works for every currency, including those with no ISO minor unit. A negative
  scale is rejected (`IllegalArgumentException`); use a step for tens, hundreds or
  thousands.
- `roundedToStep(step, rounding)` rounds to a multiple of `step` (`1000`, `5`, `0.05`).
  The value stays in the currency's units and gets the step's scale, so a step of
  `1000` gives a whole-unit amount like `2000`, never `2E+3`. A step that is not
  positive is rejected.
- `amountExact(scale)` returns the amount at exactly `scale` fraction digits, padding
  with zeros (`1234.5` at scale 2 is `1234.50`), for a format that demands a fixed
  scale. It never rounds: more significant digits than `scale` throw
  `IllegalArgumentException`.
- `amountInUnitsOf(step)` counts whole steps: `25000 HUF` in thousands is `25`, the
  number a return line in thousands of forints holds. It never rounds either; round with
  `roundedToStep` first if the amount may not be a multiple.
- `Money.ofUnits(units, step, currency)` goes back:
  `ofUnits(BigDecimal("25"), BigDecimal("1000"), HUF)` is `25000 HUF`.

> [!TIP]
> Remember `RoundingMode` semantics on negative amounts: `HALF_UP` and `DOWN` are
> symmetric around zero (`-1500` → `-2000`, `-1999` → `-1000` respectively); `FLOOR`
> and `CEILING` are not. `HALF_EVEN` rounds an exact half to the even neighbour
> (`2500` → `2000`, `1500` → `2000`).

## Division and ratios

`Money` has no `/` operator, because a quotient almost never fits in a finite decimal.
`div` takes the scale and rounding mode the result is rounded to:

```kotlin
val gross = Money(BigDecimal("1000"), CurrencyCode.HUF)
val vatInGross = (gross * 27).div(127, 0, RoundingMode.HALF_UP)   // 213 HUF, the VAT in a 27% gross amount
val perPerson = bill.div(BigDecimal("3"), 2, RoundingMode.HALF_EVEN)
```

`ratioTo` divides two amounts in the same currency and returns a plain `BigDecimal`,
e.g. the deductible share in a proportional VAT deduction:

```kotlin
val share = taxableTurnover.ratioTo(totalTurnover, 4, RoundingMode.HALF_UP)  // 0.7500
val deductible = (inputVat * share).roundedTo(0, RoundingMode.HALF_UP)
```

Both also come in a precision form, for an intermediate value you round again later.
`MathContext` counts significant digits, not fraction digits:

```kotlin
val daily = yearly.div(BigDecimal(365), MathContext.DECIMAL64)          // 16 significant digits
val share = taxableTurnover.ratioTo(totalTurnover, MathContext.DECIMAL64)
val perDay = yearly.div(ChronoUnit.DAYS.between(start, end), 2, RoundingMode.HALF_UP) // Long divisor
```

`MathContext.UNLIMITED` throws `ArithmeticException` for a quotient that doesn't
terminate (`1 / 3`), so give it a finite precision.

Dividing by zero (in any of these methods) throws `PlatformException(MoneyError.DIVISION_BY_ZERO)`
(`money.division_by_zero`, 500: a programming error, not bad input). `ratioTo` across
currencies throws `CurrencyMismatchException`. `div` rounds one quotient; to share an
amount out without losing a unit, use `split`.

### Splitting an amount

`split(parts, scale, remainder)` cuts an amount into `parts` shares that sum to it
exactly. Each share starts as the amount divided by `parts`, truncated toward zero at
`scale` fraction digits, and `remainder` (a `SplitRemainder`, no default) says where
the rest goes:

```kotlin
val yearly = Money(BigDecimal("100"), CurrencyCode.HUF)

yearly.split(3, 0, SplitRemainder.FIRST)    // 34, 33, 33
yearly.split(3, 0, SplitRemainder.LAST)     // 33, 33, 34
yearly.split(3, 2, SplitRemainder.SPREAD)   // 33.34, 33.33, 33.33
Money(BigDecimal("11"), CurrencyCode.HUF).split(4, 0, SplitRemainder.SPREAD) // 3, 3, 3, 2
```

- `FIRST` or `LAST` give the whole rest to one share. If the amount has more fraction
  digits than `scale`, that share keeps them (`10.005` in 3 at scale 2 with `LAST` is
  `3.33, 3.33, 3.345`).
- `SPREAD` adds one smallest unit (`0.01` at scale 2) to each share from the first until
  the rest is used up, so shares differ by at most that unit. It needs an amount with
  no more fraction digits than `scale`, and throws `IllegalArgumentException` otherwise.
- A negative amount splits into negative shares; the rest is negative too.
- `parts` must be at least 1 and `scale` not negative.

## Behaviour under failure

| Call | Fails with |
| --- | --- |
| `div`, `ratioTo` with a zero divisor | `PlatformException(MoneyError.DIVISION_BY_ZERO)`, `money.division_by_zero`, 500 |
| `roundedTo`, `div`, `ratioTo` with a negative scale | `IllegalArgumentException` |
| `roundedToStep` with a step ≤ 0 | `IllegalArgumentException` |
| `split` with fewer than 1 part, a negative scale, or `SPREAD` on an amount finer than the scale | `IllegalArgumentException` |
| `amountExact` with more digits than the scale; `amountInUnitsOf` on an amount that is not a multiple | `IllegalArgumentException` |
| `scaledToCurrency` on a currency with no minor unit | `PlatformException(MoneyError.NO_MINOR_UNIT)`, `money.no_minor_unit`, 500 |

There is **no implicit rounding and no scale normalization**. `10.00 * 3` naturally
preserves scale to `30.00` because `BigDecimal` arithmetic does, but nothing in `Money`
enforces a fixed number of decimal places unless you call a rounding method yourself.

## Gotchas

- There is no `/` operator on purpose: `div` makes you name the scale and rounding, and
  `split` shares an amount out without losing the remainder.
- `scaledToCurrency`/`scaledToCurrencyOrSelf` keep their `HALF_EVEN` default for
  compatibility. `roundedTo`/`roundedToStep`/`div`/`ratioTo`/`split` have no default.
- Currencies with no defined minor unit (`defaultFractionDigits == null`) make
  `scaledToCurrency` throw — see
  [Currencies with no minor unit](#currencies-with-no-minor-unit) above.

## Next steps

- [Convert between currencies](money-conversion.md): apply an `ExchangeRate`, then round
  the result here.
- [Send and store Money](money-wire-and-storage.md): choose a `numeric` scale for the
  amounts you keep.
- [Create and compare amounts](money.md): the basics of `Money` and `CurrencyCode`.
