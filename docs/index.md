# spring-platform documentation

Full index of every page. Start at the [README](../README.md) if you haven't yet — it's
the front door with a 10-minute quick start and the feature map.

## Start here

- [Getting started](getting-started.md) — install, minimal app, first run.
- [Concepts](concepts.md) — the mental model, one diagram, every term defined once.
- [Kotlin Backend Foundation](kotlin-backend-foundation.md) — the reference guide for
  generating a new backend project on these libraries.

## Guides (basic → advanced)

1. [Errors and Problems](guides/errors-and-problems.md)
2. [Money](guides/money.md)
3. [Pagination (`Cursor`/`CursorCodec`)](guides/pagination.md)
4. [Domain events and ids](guides/domain-events-and-ids.md)
5. [Clock discipline](guides/clock.md)
6. [Authentication](guides/authentication.md)
7. [Authorization](guides/authorization.md)
8. [Idempotency](guides/idempotency.md)
9. [ETag / optimistic locking](guides/etag.md)
10. [Observability](guides/observability.md)
11. [Schema migrations](guides/schema-migrations.md)
12. [Overriding any auto-configured bean](guides/overriding-beans.md)

## Reference

- [Configuration](reference/configuration.md) — every property, type, default.
- [API](reference/api.md) — every public type's contract, grouped by package.
- [Schema](reference/schema.md) — every table, column, index, and upgrade path.

## Operating and testing

- [Operations](operations.md) — deploying, monitoring, operator endpoints, runbook.
- [Testing](testing.md) — fixtures, deterministic clocks, complete test examples.
- [Advanced](advanced.md) — extension points, multi-instance behavior, tenancy,
  performance, embedding without Spring Boot, the full worked-example walkthrough.

## When something's wrong

- [Troubleshooting](troubleshooting.md) — exact error message → cause → fix.
- [FAQ](faq.md) — "why doesn't this library do X" design-decision questions.

## Design rationale

- [`docs/tenancy.md`](tenancy.md) — the tenant-agnostic rule, in full.
- [`docs/adr/0001-design.md`](adr/0001-design.md) — why four modules, why this security
  model, why RFC 9457, why clock discipline.

## Project history

- [`CHANGELOG.md`](../CHANGELOG.md)
- [`AGENTS.md`](../AGENTS.md) — build/test/release conventions for working *on* this
  repository (not for consuming it).
