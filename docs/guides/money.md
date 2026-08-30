# Money

Module: `platform-core` (`com.g33ry.platform.core.money`).

## Why

Representing money as a raw `BigDecimal` (or worse, a `Double`) makes it easy to
accidentally add two different currencies together, or to compare `1.10` and `1.1` as
unequal because of `BigDecimal.equals`'s scale sensitivity. `Money` pairs an amount with
its currency and enforces same-currency arithmetic, without imposing a rounding policy
your domain doesn't need.

## How

```kotlin
val price = Money.of("19.99", "USD")
val tax = Money.of("1.60", "USD")
val total = price + tax          // 21.59 USD

val discounted = price * BigDecimal("0.9")
val negated = -price

price > tax        // true, same-currency comparison
Money.of("1.10", "USD") == Money.of("1.1", "USD")  // true — numeric value, not BigDecimal.equals
```

`Money.zero(currency)` is a convenient starting point for folding a list:

```kotlin
val orderTotal = lineItems.fold(Money.zero(usd)) { acc, item -> acc + item.price }
```

## Configuration

None — `Money` has no Spring wiring, no bean, no property. It's a plain value type you
construct directly.

## Behaviour under failure

Combining two different currencies (`+`, `-`, or a comparison) throws
`CurrencyMismatchException` (an `IllegalArgumentException`), never silently converts:

```kotlin
Money.of("10", "USD") + Money.of("10", "EUR")
// CurrencyMismatchException: Cannot combine USD and EUR
```

`times`/`unaryMinus` never throw a currency mismatch — they're single-currency/single-operand
operations by construction.

There is **no rounding, no scale normalization, and no `div` operator**. `10.00 * 3`
naturally preserves scale to `30.00` because `BigDecimal` arithmetic does, but nothing
in `Money` enforces a fixed number of decimal places. If your domain needs rounding
(e.g. always round to 2 decimal places after a percentage calculation), apply
`BigDecimal.setScale(2, RoundingMode.HALF_EVEN)` (or your policy of choice) to
`money.amount` yourself and rebuild a `Money` from the result.

## Testing it

```kotlin
assertThat(Money.of("19.99", "USD")).isEqualTo(Money.of("19.99", "USD"))
assertThatThrownBy { Money.of("10", "USD") + Money.of("10", "EUR") }
    .isInstanceOf(CurrencyMismatchException::class.java)
    .hasMessageContaining("USD")
    .hasMessageContaining("EUR")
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
