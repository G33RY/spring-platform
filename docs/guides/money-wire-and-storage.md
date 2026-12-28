# Send and store Money

Modules: `platform-web` (`hu.gergoimre.platform.web.json`) for JSON; `platform-core`
(`hu.gergoimre.platform.core.money`) for JDBC.

A `Money` keeps its exact amount on the way out and back in: as a JSON string in an API,
and as an exact `numeric` column in the database. On this page you'll put `Money` in a
request or response DTO, and store and read it with JDBC.

## Putting `Money` on the wire

`platform-core` has no Jackson dependency (and never will — see
[the tenancy rule](../tenancy.md) for why every module here stays deliberately
narrow). `platform-web` registers `MoneyJacksonModule` as the
`platformMoneyJacksonModule` bean, and Boot adds every `JacksonModule` bean to its
`JsonMapper`, so a `Money` property in a request or response DTO needs no code:

```json
{"total": {"amount": "1234.50", "currency": "HUF"}}
```

The amount is a JSON string holding the exact `BigDecimal` text, never a JSON number
(a client may parse a number as a binary float, and `0.1 + 0.2` is not `0.3` there).
The currency is the alphabetic code. The test that pins the shape:

<!-- include: platform-web/src/test/kotlin/hu/gergoimre/platform/web/json/MoneyJacksonModuleTest.kt#L44-L52 -->
```kotlin
    @Test
    fun `round-trips Money inside a DTO, including a null one`() {
        val invoice = Invoice(Money(BigDecimal("-10.005"), CurrencyCode.EUR), null)

        val json = mapper.writeValueAsString(invoice)

        assertThat(json).isEqualTo("""{"total":{"amount":"-10.005","currency":"EUR"},"discount":null}""")
        assertThat(mapper.readValue<Invoice>(json)).isEqualTo(invoice)
    }
```

### What reading accepts

Reading accepts only that shape, and the amount must be a plain decimal with at most 18
digits before the point and 8 after it (`MoneyJacksonModule.MAX_INTEGER_DIGITS` and
`MAX_FRACTION_DIGITS`), such as `"-123456789012345678.12345678"`. That covers any real
price, total or quantity of a metal.

It also keeps an attacker from sending `"1e1000000000"`: a few bytes that stand for a
billion-digit number, which would cost seconds of CPU or the whole heap the first time
it is scaled or printed. Exponents, a leading `+`, `.5`, `10.` and digits from other
scripts are refused for the same reason.

A numeric `amount`, a missing field, any other amount text, or an unknown (or
lower-case) currency code is a Jackson input mismatch, which `FrameworkExceptionHandler`
renders as `400` with `code = request.malformed` and the DTO field in `field` (see
[Errors and Problems](errors-and-problems.md)). A JSON `null` for a nullable `Money?`
property is `null`. The limit applies only where JSON enters the application;
arithmetic on `Money` in your own code is not limited.

> [!WARNING]
> **What else follows this shape.** The module decides the JSON of every `Money` that
> Boot's `JsonMapper` writes, not only in API responses: a `jsonb` column, an outbox or
> audit payload, and anything you hash or sign over its JSON follow it too.
>
> An application that persists or hashes JSON should snapshot `Money` into its own
> types first (for example an `amount: String` and a `currency: CurrencyCode`), so what
> it stored can't change with this module, or turn the module off with
> `platform.web.json.money.enabled=false`.

### Your own `JsonMapper`, or another shape

Building your own `JsonMapper` (a test, a non-Boot context)? Add the module yourself:
`JsonMapper.builder().addModule(MoneyJacksonModule())`. To change the shape, define
your own bean named `platformMoneyJacksonModule`; to drop it, set
`platform.web.json.money.enabled=false` (the `Json`/`JsonMoney` properties classes).
See the [configuration reference](../reference/configuration.md) for the property.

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

<!-- include: platform-web/src/test/kotlin/hu/gergoimre/platform/web/money/MoneyPersistenceTest.kt#L44-L63 -->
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

`platform-core` has three JDBC helpers in `hu.gergoimre.platform.core.money`:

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

## Behaviour under failure

| Call | Fails with |
| --- | --- |
| Reading a `Money` from JSON with a numeric, malformed or over-long amount, a missing field, or an unknown currency | `400`, `code = request.malformed` |
| `getMoney` on a `NULL` column or unknown stored code | `IllegalStateException` |

## Next steps

- [Return errors as problem details](errors-and-problems.md): how the `400
  request.malformed` response is rendered.
- [Configuration reference](../reference/configuration.md): `platform.web.json.money.enabled`
  and every other property.
- [Create and compare amounts](money.md): the basics of `Money` and `CurrencyCode`.
