# Money

Module: `platform-core` (`com.g33ry.platform.core.money`).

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

`Money.zero(currency)` is a convenient starting point for folding a list:

```kotlin
val orderTotal = lineItems.fold(Money.zero(CurrencyCode.USD)) { acc, item -> acc + item.price }
```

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
decimal places a normally-presented amount has. `scaledToCurrency` scales a `Money`'s
amount to that count:

```kotlin
Money(BigDecimal("19.995"), CurrencyCode.USD).scaledToCurrency()                 // 20.00 USD (HALF_EVEN)
Money(BigDecimal("19.995"), CurrencyCode.USD).scaledToCurrency(RoundingMode.DOWN) // 19.99 USD
Money(BigDecimal("125"), CurrencyCode.JPY).scaledToCurrency()                    // 125 JPY (0 fraction digits)
```

**`Money` never calls this implicitly.** Every arithmetic operation (`plus`, `minus`,
`times`, `unaryMinus`) preserves whatever scale `BigDecimal` arithmetic naturally
produces — call `scaledToCurrency` yourself at the point in your domain where an amount
needs to become presentable or storable (e.g. right before writing to a `numeric(19,4)`
column, or right before rendering to a customer).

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

## Putting `Money` on the wire

`platform-core` has no Jackson dependency (and never will — see
[the tenancy rule](../tenancy.md) for why every module here stays deliberately
narrow), so `Money` itself isn't directly `@JsonCreator`/`@JsonProperty`-annotated. The
recommended pattern is a small DTO in your own project: a `String` for the amount
(never a JSON number — floating-point can't represent every decimal value exactly) and
`CurrencyCode` for the currency, which Jackson serializes as its enum name with no extra
module needed on top of whatever Jackson setup your project already has.

<!-- include: examples/single-tenant/src/main/kotlin/com/g33ry/platform/examples/singletenant/MoneyDto.kt -->
```kotlin
package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.core.money.CurrencyCode
import com.g33ry.platform.core.money.Money

/**
 * The recommended shape for putting a [Money] value on the wire - see
 * docs/guides/money.md. `amount` stays a `String` (never a JSON number - floating-point
 * can't represent every decimal value exactly, e.g. `0.1 + 0.2`) and `currency` is
 * [CurrencyCode] itself, which Jackson serializes as its name with no extra module
 * needed - `platform-core` stays Jackson-free.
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

None — `Money` and `CurrencyCode` have no Spring wiring, no bean, no property. They're
plain value types you construct directly.

## Behaviour under failure

Combining two different currencies (`+`, `-`, or a comparison) throws
`CurrencyMismatchException` (an `IllegalArgumentException`), never silently converts:

```kotlin
Money(BigDecimal.TEN, CurrencyCode.USD) + Money(BigDecimal.TEN, CurrencyCode.EUR)
// CurrencyMismatchException: Cannot combine USD and EUR
```

`times`/`unaryMinus` never throw a currency mismatch — they're single-currency/single-operand
operations by construction.

There is **no rounding, no scale normalization, and no `div` operator**. `10.00 * 3`
naturally preserves scale to `30.00` because `BigDecimal` arithmetic does, but nothing
in `Money` enforces a fixed number of decimal places unless you call
`scaledToCurrency` yourself.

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
- No division operator exists on purpose — dividing money safely requires a rounding
  and remainder-distribution policy this library deliberately doesn't impose. Implement
  it in your own domain if you need it.
- Currencies with no defined minor unit (`defaultFractionDigits == null`) make
  `scaledToCurrency` throw — see
  [Currencies with no minor unit](#currencies-with-no-minor-unit) above.
