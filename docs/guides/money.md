# Create and compare amounts

Module: `platform-core` (`hu.gergoimre.platform.core.money`); JSON support in
`platform-web` (`hu.gergoimre.platform.web.json`).

`Money` pairs a `BigDecimal` amount with its currency, so two currencies can't be added
by accident and `1.10` equals `1.1`. Its currency is `CurrencyCode`, a closed enum (see
[the FAQ](../faq.md#why-is-the-currency-an-enum-not-a-string-or-javautilcurrency) for
why).

On this page you'll create amounts, do same-currency arithmetic, compare and sum them,
check a currency, and parse an amount that arrives as text. The rest of `Money` has its
own pages:

- [Round, divide and split](money-rounding.md)
- [Convert between currencies](money-conversion.md)
- [Send and store Money](money-wire-and-storage.md)

## How

```kotlin
val price = Money(BigDecimal("19.99"), CurrencyCode.USD)
val tax = Money(BigDecimal("1.60"), CurrencyCode.USD)
val total = price + tax          // 21.59 USD

val discounted = price * BigDecimal("0.9")
val negated = -price

price > tax        // true, same-currency comparison
Money(BigDecimal("1.10"), CurrencyCode.USD) == Money(BigDecimal("1.1"), CurrencyCode.USD)  // true — numeric value, not BigDecimal.equals
```

> [!IMPORTANT]
> **`Money` never rounds implicitly.** Every arithmetic operation (`plus`, `minus`,
> `times`, `unaryMinus`, `convert`) preserves whatever scale `BigDecimal` arithmetic
> naturally produces. Round yourself, where a rule says to: see
> [Round, divide and split](money-rounding.md).

### Sums, signs and extremes

```kotlin
val orderTotal = lineItems.map { it.price }.sum(CurrencyCode.USD)  // empty list -> 0 USD
val refund = Money(BigDecimal("-12.50"), CurrencyCode.EUR)
refund.isNegative   // true; also isZero, isPositive
refund.signum       // -1 (0 for zero, 1 for positive)
refund.abs()        // 12.50 EUR

val cheapest = prices.min()           // Comparable: min(), max(), minOf(a, b), maxOf(a, b)
val capped = minOf(claimed, limit)
```

`sum(currency)` takes the currency explicitly so an empty list still has one, and throws
`CurrencyMismatchException` if any element is in another currency. `min`/`max` need no
`Money`-specific helper: they go through `compareTo`, which throws the same exception
across currencies. `Money.zero(currency)` is still there for a hand-written fold.

### Checking the currency and the precision

```kotlin
fun assessVat(base: Money): Money {
    base.requireCurrency(CurrencyCode.HUF)   // CurrencyMismatchException "Expected HUF, was EUR"
    // ...
}

Money(BigDecimal("10.005"), CurrencyCode.EUR).hasMoreDecimalsThanCurrency()   // true
Money(BigDecimal("10.500"), CurrencyCode.EUR).hasMoreDecimalsThanCurrency()   // false: trailing zeros don't count
```

`requireCurrency` returns the amount, so it also works inline. `hasMoreDecimalsThanCurrency`
compares the amount's significant fraction digits with the ISO minor unit, e.g. to flag an
invoice line that can't be paid as written; like `scaledToCurrency` it throws
`money.no_minor_unit` for a currency without one.

### Parsing at a boundary

`Money.of(amount: String, currency)` and `Money.of(amount: String, currencyCode: String)`
exist for the one place an amount and/or currency genuinely start life as text — a
request body, a config value, a CSV import:

```kotlin
val fromRequest = Money.of("19.99", "USD")            // both amount and currency as text
val fromDto = Money.of(dto.amount, dto.currency)       // amount as text, currency already typed
```

Once parsed, keep working with the typed `Money(BigDecimal, CurrencyCode)` form (or
`Money.of(BigDecimal, CurrencyCode)`, an alias for the same thing) — don't re-parse a
`BigDecimal` you already have back through the `String` overload.

## `CurrencyCode`

`CurrencyCode` is an `enum class` with one constant per currency that Frankfurter v2
serves exchange rates for — 165 constants. The enum is the only currency source: it
carries the metadata a consumer needs, so there is no separate currency table to keep in
sync. Each constant carries:

```kotlin
enum class CurrencyCode(
    val numericCode: Int?,            // ISO 4217 numeric code, e.g. 840 for USD; null for CMD, CNH, GGP, IMP, JEP
    val defaultFractionDigits: Int?,  // ISO 4217 minor units: 0 for JPY, 2 for most, 3 for BHD/KWD; null where none
    val displayName: String,          // English name, e.g. "United States Dollar"
    val symbol: String,               // e.g. "$"; the code itself where Frankfurter has no symbol (CMD)
    val symbolPosition: SymbolPosition, // BEFORE or AFTER the amount
    val displayFractionDigits: Int = defaultFractionDigits ?: 2, // digits to show; HUF overrides to 0
) {
    USD(840, 2, "United States Dollar", "$", SymbolPosition.BEFORE),
    EUR(978, 2, "Euro", "€", SymbolPosition.AFTER),
    HUF(348, 2, "Hungarian Forint", "Ft", SymbolPosition.AFTER, displayFractionDigits = 0),
    // ... every other currency
}
```

`code` (the alphabetic code, e.g. `"USD"`) is a computed property equal to the
constant's own `name` — there's no separate field to fall out of sync.

`symbolPosition` follows one rule: `AFTER` for currencies issued in European states
(euro area, other EU/EEA states, Balkans, Central, Eastern and Nordic Europe, Russia,
Ukraine, Belarus, Moldova), `BEFORE` for everything else, including the UK,
Switzerland and Turkey.

`displayFractionDigits` is a display rule, separate from ISO 4217: `HUF` has an ISO
minor unit of 2 but displays with 0 digits. `defaultFractionDigits` keeps its ISO
meaning and is the only value `scaledToCurrency` uses.

The enum has no `java.util.Currency` bridge: several codes (`CMD`, `CNH`, `GGP`, `IMP`,
`JEP`, and the precious metals) are not ISO 4217 currencies or have no minor unit, so
the JDK cannot represent them all.

### Resolving a code

```kotlin
val currency = CurrencyCode.of("EUR")        // CurrencyCode.EUR
val maybe = CurrencyCode.ofOrNull("ZZZ")      // null, does not throw
```

`of` throws `PlatformException(MoneyError.UNKNOWN_CURRENCY)` (`money.unknown_currency`,
400) for a code it doesn't recognise — never `IllegalArgumentException`. So a bad
currency code arriving in a request body renders as a normal RFC 9457 problem response
through `platform-web`'s `FrameworkExceptionHandler`, the same as any other domain
error.

The rejected code is carried in the response's `invalidCurrency` property, never in
`code`, which always stays the stable `money.unknown_currency`. Use `ofOrNull` when you
want to branch on validity yourself instead of catching an exception.

## Configuration

No properties. `Money`, `CurrencyCode` and `ExchangeRate` are plain value types you
construct directly. The only bean is `platform-web`'s `platformMoneyJacksonModule`
(see [Send and store Money](money-wire-and-storage.md#putting-money-on-the-wire)).

## Behaviour under failure

Combining two different currencies (`+`, `-`, or a comparison) throws
`CurrencyMismatchException` (an `IllegalArgumentException`), never silently converts:

```kotlin
Money(BigDecimal.TEN, CurrencyCode.USD) + Money(BigDecimal.TEN, CurrencyCode.EUR)
// CurrencyMismatchException: Cannot combine USD and EUR
```

`times`/`unaryMinus`/`div` never throw a currency mismatch — they're single-currency
operations by construction. `ratioTo`, `sum` and `convert` (against the rate's `from`)
do.

| Call | Fails with |
| --- | --- |
| `requireCurrency` with another currency | `CurrencyMismatchException` |
| `hasMoreDecimalsThanCurrency` on a currency with no minor unit | `PlatformException(MoneyError.NO_MINOR_UNIT)`, 500 |
| `CurrencyCode.of` with an unknown code | `PlatformException(MoneyError.UNKNOWN_CURRENCY)`, `money.unknown_currency`, 400 |

Rounding, division and splitting failures are listed on
[Round, divide and split](money-rounding.md#behaviour-under-failure); exchange-rate
failures on [Convert between currencies](money-conversion.md); database read failures on
[Send and store Money](money-wire-and-storage.md#storing-money).

## Testing it

```kotlin
assertThat(Money(BigDecimal("19.99"), CurrencyCode.USD)).isEqualTo(Money(BigDecimal("19.99"), CurrencyCode.USD))
assertThatThrownBy { Money(BigDecimal.TEN, CurrencyCode.USD) + Money(BigDecimal.TEN, CurrencyCode.EUR) }
    .isInstanceOf(CurrencyMismatchException::class.java)
    .hasMessageContaining("USD")
    .hasMessageContaining("EUR")
assertThatThrownBy { CurrencyCode.of("ZZZ") }
    .isInstanceOf(PlatformException::class.java)
    .extracting { (it as PlatformException).errorType }
    .isEqualTo(MoneyError.UNKNOWN_CURRENCY)
```

## Gotchas

> [!WARNING]
> The primary constructor (`Money(amount, currency)`) performs **no validation** — a
> negative amount, or any `BigDecimal`, is accepted directly. If your domain forbids
> negative money, check for it at your own boundary.

- `Money` is a plain class with hand-rolled `equals`/`hashCode`, not a `data class` —
  this is deliberate, so `equals` can compare by numeric value
  (`amount.compareTo(other.amount) == 0`) rather than `BigDecimal.equals`'s
  scale-sensitive comparison. `hashCode` correspondingly uses
  `amount.stripTrailingZeros().hashCode()` to stay consistent.
- Upgrading from a 0.x release? See [Upgrade from 0.x](../upgrading.md#money).

## Next steps

- [Round, divide and split](money-rounding.md): round to a currency or a legal unit,
  divide, and share an amount out exactly.
- [Convert between currencies](money-conversion.md): apply an `ExchangeRate`.
- [Send and store Money](money-wire-and-storage.md): the JSON shape and the two-column
  database layout.
