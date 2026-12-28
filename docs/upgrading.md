# Upgrade from 0.x

The steps for upgrading an application across the 0.x releases that changed what it
must do. Every other change, release by release, is in the
[CHANGELOG](../CHANGELOG.md).

## Money

### From 0.9.x

0.10.0 only adds to `Money`, with one behaviour change if you return `Money` from a
controller directly:

- With `platform-web`, `Money` now serializes as `{"amount":"…","currency":"…"}`. Before,
  Jackson wrote it as a bean, with the amount as a JSON number. A DTO that already
  carried `amount: String` and `currency: CurrencyCode` (the pattern the Money guide used
  to recommend) has the same wire shape; you can replace it with `Money`. Set
  `platform.web.json.money.enabled=false` to keep the old bean shape.
- `CurrencyMismatchException` exposes `left` and `right` and takes an optional message.

### From 0.8.x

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

### From 0.3.x

0.4.0 replaced `Money`'s `java.util.Currency` currency with `CurrencyCode`; 0.5.0
removed the deprecated `java.util.Currency` constructor entirely:

- `Money.of("10.00", "EUR")` (the string overload) still compiles unchanged — it
  resolves through `CurrencyCode.of` once, at the edge.
- `Money(amount, Currency.getInstance("EUR"))` becomes
  `Money(amount, CurrencyCode.EUR)`. There is no `java.util.Currency` constructor
  anymore.
- Any code reading `money.currency.currencyCode` becomes `money.currency.code`.

## Schema: from a hand-copied schema (pre-0.3.0)

Before 0.3.0, the instruction was to copy `V1__idempotency.sql` / `V1__roles.sql` into
your own Flyway migrations directory. If your project did, you do **not** need to drop
those tables or migrations, and switching to `migrate` is safe and automatic.

Set `platform.web.schema.management=migrate` /
`platform.security.schema.management=migrate`. On first run, each module's initializer
finds the table (`idempotency_keys` / `roles`) with no matching history table
(`platform_web_schema_history` / `platform_security_schema_history`). It then baselines
its own history table at version `1` (recorded with `type = BASELINE`, not `SQL`)
instead of re-running, and failing on, a `CREATE TABLE` that already succeeded.

Your own copied migration file can then be deleted at your convenience. It's inert going
forward either way, since your application's own Flyway instance and each library's
embedded instance track completely separate history tables.

The baseline writes one INFO log line, `{table} already present with no {history}
history table - baselining at version {N}...`, listed with the other log lines in
[Operations: Logs worth alerting on](operations.md#logs-worth-alerting-on).

## Next steps

- [CHANGELOG](../CHANGELOG.md): every change in every release, including 1.0.0.
- [Run the library's migrations](guides/schema-migrations.md): how `none`, `validate`
  and `migrate` work from now on.
- [Create and compare amounts](guides/money.md): the current `Money` API.
