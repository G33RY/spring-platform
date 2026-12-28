# Convert between currencies

Module: `platform-core` (`hu.gergoimre.platform.core.money`).

`Money` never converts silently: you pass the rate you used, so the conversion is always
explicit. On this page you'll build an `ExchangeRate`, convert an amount with it and
round the result.

## How

An `ExchangeRate` says how many units of `to` a `unit` of `from` (default 1) is worth,
and `convert` applies it:

```kotlin
val mnbRate = ExchangeRate(CurrencyCode.EUR, CurrencyCode.HUF, BigDecimal("391.25"))

val invoiceTotal = Money(BigDecimal("123.45"), CurrencyCode.EUR)
val inHuf = invoiceTotal.convert(mnbRate)                    // 48299.8125 HUF, not rounded
val payable = inHuf.roundedTo(0, RoundingMode.HALF_UP)        // 48300 HUF

// A rate published per 100 units goes in as published:
val jpy = ExchangeRate(CurrencyCode.JPY, CurrencyCode.HUF, BigDecimal("251.48"), unit = 100)
Money(BigDecimal("12345"), CurrencyCode.JPY).convert(jpy)     // 31045.206 HUF
```

> [!IMPORTANT]
> The result is not rounded. Round it with `roundedTo`/`scaledToCurrency` where your
> rule says: see [Round, divide and split](money-rounding.md).

## What `convert` and `ExchangeRate` guarantee

- `convert` checks that `rate.from` is the amount's currency and throws
  `CurrencyMismatchException` ("Cannot convert USD with a EUR to HUF rate") otherwise.
  The exception's `left` is the amount's currency and `right` the rate's source.
- `convert` computes `amount * rate / unit`. It is exact when `unit` is a power of ten
  (1, 10, 100, ...), which covers published quotes; any other `unit` is divided to 34
  significant digits (`MathContext.DECIMAL128`). `perUnit` is the value of one unit.
- `ExchangeRate` requires `rate > 0` and `unit >= 1`, and a rate whose `from` equals
  `to` must equal its `unit`. Equality compares the value per unit exactly, so
  100 JPY = 251.48 HUF equals 1 JPY = 2.5148 HUF, and `391.25` equals `391.2500`.

## Behaviour under failure

| Call | Fails with |
| --- | --- |
| `convert` with a rate whose `from` is another currency | `CurrencyMismatchException` |
| `ExchangeRate` with a rate ≤ 0, a unit < 1, or `from == to` with a rate other than its unit | `IllegalArgumentException` |

## Gotchas

> [!WARNING]
> `ExchangeRate` carries no date or source. Which publisher's rate for which day was
> used is your record to keep next to it (e.g. your own `RateQuote(date, source, rate)`
> row), in the shape your audit rules need.

## Next steps

- [Round, divide and split](money-rounding.md): round the converted amount to the unit
  your rule says.
- [Send and store Money](money-wire-and-storage.md): store the converted, unrounded
  amount at a precise enough scale.
- [Create and compare amounts](money.md): the basics of `Money` and `CurrencyCode`.
