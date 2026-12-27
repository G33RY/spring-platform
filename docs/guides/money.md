# Money

Module: `platform-core` (`com.g33ry.platform.core.money`); JSON support in
`platform-web` (`com.g33ry.platform.web.json`).

## Why

Representing money as a raw `BigDecimal` (or worse, a `Double`) makes it easy to
accidentally add two different currencies together, or to compare `1.10` and `1.1` as
unequal because of `BigDecimal.equals`'s scale sensitivity. `Money` pairs an amount with
its currency and enforces same-currency arithmetic, without imposing a rounding policy
your domain doesn't need.

The currency itself is `CurrencyCode`, a closed enum, not a raw `String` or
`java.util.Currency`. A `String` currency lets a typo (`"USD "`, `"usd"`, `"UDS"`) sit
silently in a database column until it blows up an equality check or a payment call; an
enum makes that a compile error everywhere except the one place a currency genuinely
starts life as text — a request body or a config value. `java.util.Currency` itself
isn't used directly because it's a JDK type with JDK-version-dependent contents (the set
of known currencies, and which ones are considered current, changes between JDK
releases) — `CurrencyCode` pins a specific, tested, versioned set that ships and evolves
with this library instead.

The same principle applies to the amount: a raw `String` amount can carry a typo or a
locale-formatting mistake (`"19,99"`) just as easily as a raw `String` currency can.
`BigDecimal` makes an amount a checked, arithmetic-capable value everywhere except the
one place it genuinely starts life as text — a request body, a config value, a CSV
import.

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
400) for a code it doesn't recognise — never `IllegalArgumentException` — so a bad
currency code arriving in a request body renders as a normal RFC 9457 problem response
through `platform-web`'s `FrameworkExceptionHandler`, the same as any other domain
error, with the rejected code carried in the response's `invalidCurrency` property
(never in `code`, which always stays the stable `money.unknown_currency`). Use
`ofOrNull` when you want to branch on validity yourself instead of catching an
exception.

## Minor units and rounding

`defaultFractionDigits` is the currency's minor-unit count from ISO 4217 — how many
decimal places a normally-presented amount has. `scaledToCurrency(rounding)` scales a
`Money`'s amount to that count, with the rounding mode you name:

```kotlin
Money(BigDecimal("19.995"), CurrencyCode.USD).scaledToCurrency(RoundingMode.HALF_EVEN) // 20.00 USD
Money(BigDecimal("19.995"), CurrencyCode.USD).scaledToCurrency(RoundingMode.DOWN)      // 19.99 USD
Money(BigDecimal("125"), CurrencyCode.JPY).scaledToCurrency(RoundingMode.HALF_EVEN)    // 125 JPY (0 fraction digits)
```

The ISO minor unit is a presentation and storage convention, **not a legal rounding
rule**. HUF has 2 ISO fraction digits, but a Hungarian payable amount is whole forints
and a tax return rounds to thousands. When a rule says how to round, use `roundedTo` or
`roundedToStep` (see [Rounding to a legal unit](#rounding-to-a-legal-unit)).

**`Money` never rounds implicitly.** Every arithmetic operation (`plus`, `minus`,
`times`, `unaryMinus`, `convert`) preserves whatever scale `BigDecimal` arithmetic
naturally produces. Round yourself, at the point in your domain where a rule says an
amount is rounded (e.g. right before writing it to a `numeric(19,4)` column, or right
before rendering it to a customer).

### Currencies with no minor unit

Some currencies have no defined minor unit: `XDR`, the precious metals (`XAG`, `XAU`,
`XPD`, `XPT`), and the non-ISO codes (`CMD`, `CNH`, `GGP`, `IMP`, `JEP`). Their
`defaultFractionDigits` is `null` (`hasMinorUnit` is `false`). There
is no correct scale to round such an amount to, so `scaledToCurrency` **throws**
`PlatformException(MoneyError.NO_MINOR_UNIT)` (`money.no_minor_unit`, 500 — it's a
programming error, not bad input) rather than silently producing a wrong value. If
you're processing mixed currencies and want amounts in no-minor-unit currencies passed through unchanged,
use `scaledToCurrencyOrSelf(rounding)` — it returns `this` when `hasMinorUnit` is
`false` and delegates to `scaledToCurrency` otherwise.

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
  `roundedToStep` first if the amount may not be a multiple. `Money.ofUnits(units, step,
  currency)` goes back: `ofUnits(BigDecimal("25"), BigDecimal("1000"), HUF)` is `25000 HUF`.
- Remember `RoundingMode` semantics on negative amounts: `HALF_UP` and `DOWN` are
  symmetric around zero (`-1500` → `-2000`, `-1999` → `-1000` respectively); `FLOOR`
  and `CEILING` are not. `HALF_EVEN` rounds an exact half to the even neighbour
  (`2500` → `2000`, `1500` → `2000`).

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

## Converting between currencies

`Money` never converts silently. An `ExchangeRate` says how many units of `to` a `unit`
of `from` (default 1) is worth, and `convert` applies it:

```kotlin
val mnbRate = ExchangeRate(CurrencyCode.EUR, CurrencyCode.HUF, BigDecimal("391.25"))

val invoiceTotal = Money(BigDecimal("123.45"), CurrencyCode.EUR)
val inHuf = invoiceTotal.convert(mnbRate)                    // 48299.8125 HUF, not rounded
val payable = inHuf.roundedTo(0, RoundingMode.HALF_UP)        // 48300 HUF

// A rate published per 100 units goes in as published:
val jpy = ExchangeRate(CurrencyCode.JPY, CurrencyCode.HUF, BigDecimal("251.48"), unit = 100)
Money(BigDecimal("12345"), CurrencyCode.JPY).convert(jpy)     // 31045.206 HUF
```

- `convert` checks that `rate.from` is the amount's currency and throws
  `CurrencyMismatchException` ("Cannot convert USD with a EUR to HUF rate") otherwise.
  The exception's `left` is the amount's currency and `right` the rate's source.
- The result is not rounded. Round it with `roundedTo`/`scaledToCurrency` where your
  rule says.
- `convert` computes `amount * rate / unit`. It is exact when `unit` is a power of ten
  (1, 10, 100, ...), which covers published quotes; any other `unit` is divided to 34
  significant digits (`MathContext.DECIMAL128`). `perUnit` is the value of one unit.
- `ExchangeRate` requires `rate > 0` and `unit >= 1`, and a rate whose `from` equals
  `to` must equal its `unit`. Equality compares the value per unit exactly, so
  100 JPY = 251.48 HUF equals 1 JPY = 2.5148 HUF, and `391.25` equals `391.2500`.
- `ExchangeRate` carries no date or source. Which publisher's rate for which day was
  used is your record to keep next to it (e.g. your own `RateQuote(date, source, rate)`
  row), in the shape your audit rules need.

## Putting `Money` on the wire

Map `Money` to a DTO of your own in every API type, rather than letting one global
serializer decide its JSON. `platform-core` has no Jackson dependency (and never will —
see [the tenancy rule](../tenancy.md) for why every module here stays deliberately
narrow), and `platform-web` registers no `Money` serializer. The recommended DTO keeps
the amount a `String` (never a JSON number — a client may parse a number as a binary
float, and `0.1 + 0.2` is not `0.3` there) and the currency a `CurrencyCode`, which
Jackson writes as its code with no extra module:

<!-- include: examples/single-tenant/src/main/kotlin/com/g33ry/platform/examples/singletenant/MoneyDto.kt -->
```kotlin
package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money

/**
 * The recommended shape for putting a [Money] value on the wire - see
 * docs/guides/money.md. Mapping each DTO explicitly keeps the JSON in this type's hands:
 * no global serializer decides it, so it can't change under JSON you have stored or
 * hashed. `amount` stays a `String` (never a JSON number - floating-point can't represent
 * every decimal value exactly, e.g. `0.1 + 0.2`) and `currency` is [CurrencyCode] itself,
 * which Jackson writes as its code with no extra module.
 */
data class MoneyDto(
    val amount: String,
    val currency: CurrencyCode,
)

fun Money.toDto(): MoneyDto = MoneyDto(amount.toPlainString(), currency)

fun MoneyDto.toMoney(): Money = Money.of(amount, currency)
```

Round-trips as `{"amount":"10.00","currency":"EUR"}`:

<!-- include: examples/single-tenant/src/test/kotlin/com/g33ry/platform/examples/singletenant/MoneyDtoTest.kt -->
```kotlin
package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.KotlinModule
import java.math.BigDecimal

class MoneyDtoTest {
    private val objectMapper = JsonMapper.builder().addModule(KotlinModule.Builder().build()).build()

    @Test
    fun `a Money-carrying DTO round-trips through JSON as amount and currency name`() {
        val money = Money(BigDecimal("10.00"), CurrencyCode.EUR)

        val json = objectMapper.writeValueAsString(money.toDto())

        assertThat(json).isEqualTo("""{"amount":"10.00","currency":"EUR"}""")
        assertThat(objectMapper.readValue(json, MoneyDto::class.java).toMoney()).isEqualTo(money)
    }
}
```

**Why not a global serializer.** A `JacksonModule` bean changes the JSON of every
`Money` that Boot's `JsonMapper` writes: API responses, but also JSON you store (a
`jsonb` column, an outbox or audit payload) and anything you hash or sign over its
serialized form. Changing that module later, or adding one to a running system,
silently changes documents already written and hashes already recorded. With an
explicit DTO, each wire format changes only when you change that DTO.

### `MoneyJacksonModule` (opt-in)

`platform-web` ships `MoneyJacksonModule` (`com.g33ry.platform.web.json`) for an
application that does want one `Money` shape everywhere. It writes
`{"amount":"1234.50","currency":"HUF"}` (the exact `BigDecimal` text as a string, the
alphabetic code) and is **not registered** until you ask:

```kotlin
@Bean
fun moneyJacksonModule(): MoneyJacksonModule = MoneyJacksonModule() // Boot adds it to its JsonMapper
```

or, for one mapper only, `JsonMapper.builder().addModule(MoneyJacksonModule())`. The
test that pins the shape:

<!-- include: platform-web/src/test/kotlin/com/g33ry/platform/web/json/MoneyJacksonModuleTest.kt#L44-L52 -->
```kotlin
    @Test
    fun `round-trips Money inside a DTO, including a null one`() {
        val invoice = Invoice(Money(BigDecimal("-10.005"), CurrencyCode.EUR), null)

        val json = mapper.writeValueAsString(invoice)

        assertThat(json).isEqualTo("""{"total":{"amount":"-10.005","currency":"EUR"},"discount":null}""")
        assertThat(mapper.readValue<Invoice>(json)).isEqualTo(invoice)
    }
```

Reading accepts only that shape. A numeric `amount`, a missing field, an amount that is
not a decimal, or an unknown (or lower-case) currency code is a Jackson input mismatch,
which `FrameworkExceptionHandler` renders as `400` with `code = request.malformed` and
the DTO field in `field` (see [Errors and Problems](errors-and-problems.md)). A JSON
`null` for a nullable `Money?` property is `null`. Before you opt in globally, check
what else your `JsonMapper` writes and keeps (see above).

## Storing `Money`

Store an amount as two columns: an exact `numeric` amount and a `char(3)` currency code.

```sql
total_amount   numeric(19, 4) NOT NULL,
total_currency char(3)        NOT NULL
```

Choose the `numeric` scale for the most precise amount you keep (a converted, not yet
rounded amount has more digits than the currency's minor unit). Reading `numeric(19,4)`
gives `1234.5000`; `Money` equality is by numeric value, so that is equal to `1234.50`.

With `JdbcClient`, bind the two parts by name and read with `getMoney`:

<!-- include: platform-web/src/test/kotlin/com/g33ry/platform/web/money/MoneyPersistenceTest.kt#L44-L63 -->
```kotlin
    @Test
    fun `JdbcClient named parameters and getMoney round-trip an amount exactly`() {
        val total = Money(BigDecimal("-1234567.8912"), CurrencyCode.HUF)

        jdbc
            .sql("INSERT INTO invoice (id, total_amount, total_currency) VALUES (1, :amount, :currency)")
            .param("amount", total.amount)
            .param("currency", total.currency.code)
            .update()
        val (read, discount) =
            jdbc
                .sql("SELECT * FROM invoice WHERE id = 1")
                .query { rs, _ ->
                    val read = rs.getMoney("total_amount", "total_currency")
                    read to rs.getMoneyOrNull("discount_amount", "discount_currency")
                }.single()

        assertThat(read).isEqualTo(total)
        assertThat(discount).isNull()
    }
```

`platform-core` has three JDBC helpers in `com.g33ry.platform.core.money`:

- `PreparedStatement.setMoney(amountIndex, currencyIndex, money)` binds both columns
  for positional parameters.
- `ResultSet.getMoney(amountColumn, currencyColumn)` reads a `Money`. It throws
  `IllegalStateException` if either column is `NULL`, or if the stored code is not a
  `CurrencyCode` (wrong data in the database is not a client error, so it is not the
  400 `money.unknown_currency`).
- `ResultSet.getMoneyOrNull(amountColumn, currencyColumn)` returns `null` when both
  columns are `NULL`, and throws if only one is.
- `ResultSet.getMoney(amountColumn, currency)` and `getMoneyOrNull(amountColumn,
  currency)` read a column whose currency the schema fixes (`net_huf`) with that
  `CurrencyCode`, so no currency column is needed.

## Migrating from 0.9.x

0.10.0 mostly adds to `Money`. One change breaks compilation:

- `scaledToCurrency()` and `scaledToCurrencyOrSelf()` no longer default to `HALF_EVEN`.
  Write the mode you meant, `scaledToCurrency(RoundingMode.HALF_EVEN)` for the old
  behaviour, and check whether the call was a legal rounding that should be
  `roundedTo`/`roundedToStep` instead.

Nothing changes on the wire: a `Money` DTO you map explicitly keeps its shape, and
`MoneyJacksonModule` is new and opt-in. `CurrencyMismatchException` now exposes `left`
and `right` and takes an optional message.

## Migrating from 0.8.x

0.9.0 makes `CurrencyCode` match the Frankfurter v2 currency list exactly:

- Removed (no Frankfurter rates): `BOV`, `CHE`, `CHW`, `CLF`, `COU`, `MXV`, `USN`,
  `UYI`, `VED`, `XAD`, `XBA`, `XBB`, `XBC`, `XBD`, `XSU`, `XUA`. `CurrencyCode.of` now
  rejects them with `money.unknown_currency`.
- Added: `ANG`, `CMD`, `CNH`, `GGP`, `IMP`, `JEP`, `XAG`, `XAU`, `XPD`, `XPT`.
- `displayName` now uses Frankfurter's English names (e.g. `USD` is "United States
  Dollar", previously "US Dollar").
- `numericCode` is `Int?`; it is `null` for `CMD`, `CNH`, `GGP`, `IMP`, `JEP`.
- `toJavaCurrency()` is removed. Use `code` where a string is needed.
- New: `symbol`, `symbolPosition`, `displayFractionDigits`.

## Migrating from 0.3.x

0.4.0 replaced `Money`'s `java.util.Currency` currency with `CurrencyCode`; 0.5.0
removed the deprecated `java.util.Currency` constructor entirely:

- `Money.of("10.00", "EUR")` (the string overload) still compiles unchanged — it
  resolves through `CurrencyCode.of` once, at the edge.
- `Money(amount, Currency.getInstance("EUR"))` becomes
  `Money(amount, CurrencyCode.EUR)`. There is no `java.util.Currency` constructor
  anymore.
- Any code reading `money.currency.currencyCode` becomes `money.currency.code`.

## Configuration

No properties and no beans. `Money`, `CurrencyCode` and `ExchangeRate` are plain value
types you construct directly; `MoneyJacksonModule` is registered only if you declare it
(see [Putting `Money` on the wire](#putting-money-on-the-wire)).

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
| `div`, `ratioTo` with a zero divisor | `PlatformException(MoneyError.DIVISION_BY_ZERO)`, `money.division_by_zero`, 500 |
| `roundedTo`, `div`, `ratioTo` with a negative scale | `IllegalArgumentException` |
| `roundedToStep` with a step ≤ 0 | `IllegalArgumentException` |
| `ExchangeRate` with a rate ≤ 0, a unit < 1, or `from == to` with a rate other than its unit | `IllegalArgumentException` |
| `split` with fewer than 1 part, a negative scale, or `SPREAD` on an amount finer than the scale | `IllegalArgumentException` |
| `amountExact` with more digits than the scale; `amountInUnitsOf` on an amount that is not a multiple | `IllegalArgumentException` |
| `requireCurrency` with another currency | `CurrencyMismatchException` |
| `hasMoreDecimalsThanCurrency` on a currency with no minor unit | `PlatformException(MoneyError.NO_MINOR_UNIT)`, 500 |
| `getMoney` on a `NULL` column or unknown stored code | `IllegalStateException` |

There is **no implicit rounding and no scale normalization**. `10.00 * 3` naturally
preserves scale to `30.00` because `BigDecimal` arithmetic does, but nothing in `Money`
enforces a fixed number of decimal places unless you call a rounding method yourself.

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

- `Money` is a plain class with hand-rolled `equals`/`hashCode`, not a `data class` —
  this is deliberate, so `equals` can compare by numeric value
  (`amount.compareTo(other.amount) == 0`) rather than `BigDecimal.equals`'s
  scale-sensitive comparison. `hashCode` correspondingly uses
  `amount.stripTrailingZeros().hashCode()` to stay consistent.
- The primary constructor (`Money(amount, currency)`) performs **no validation** — a
  negative amount, or any `BigDecimal`, is accepted directly. If your domain forbids
  negative money, check for it at your own boundary.
- There is no `/` operator on purpose: `div` makes you name the scale and rounding, and
  `split` shares an amount out without losing the remainder.
- No rounding method has a default `RoundingMode`, `scaledToCurrency` and
  `scaledToCurrencyOrSelf` included (they defaulted to `HALF_EVEN` before 0.10.0).
- Currencies with no defined minor unit (`defaultFractionDigits == null`) make
  `scaledToCurrency` throw — see
  [Currencies with no minor unit](#currencies-with-no-minor-unit) above.
