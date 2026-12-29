# How-to guides

Each page here is one task, named after what you want to do. Pick the task you have; if
you are new, [build your first endpoint](../getting-started.md) first.

## Start a project

- [Generate a new backend](../kotlin-backend-foundation.md): every file of a new Kotlin
  / Spring Boot backend, in 14 steps.
- [Build a multi-tenant app](../tenancy.md): add the three pieces a multi-tenant project
  needs on top of the tenant-agnostic libraries.
- [Upgrade from 0.x](../upgrading.md): the changes an application must make when moving
  across the 0.x releases.

## Errors

- [Return errors as problem details](../guides/errors-and-problems.md): define your error
  catalogue and answer every failure as RFC 9457 JSON.

## Money

- [Create and compare amounts](../guides/money.md): make `Money` values, add them up,
  compare them and parse currency codes.
- [Round, divide and split](../guides/money-rounding.md): round to a legal unit, divide by
  a ratio and split an amount without losing a cent.
- [Convert between currencies](../guides/money-conversion.md): convert with the exchange
  rate you used, stated in the code.
- [Send and store Money](../guides/money-wire-and-storage.md): `Money` as JSON and in
  database columns.

## Sign-in

- [Choose an authentication edge](../guides/authentication.md): pick how a token becomes
  the signed-in caller.
- [Cloudflare Access](../guides/auth-cloudflare.md): a browser app behind Cloudflare
  Access.
- [OIDC bearer tokens (SPA)](../guides/auth-oidc.md): a single-page app or API client that
  signs in with an OIDC provider.
- [Cloudflare Access + Google mobile](../guides/auth-composite.md): one deployment for an
  Access-protected browser app and a mobile app.
- [Local development](../guides/auth-local.md): sign in on your laptop and in tests with
  no identity provider.

## Permissions

- [Protect endpoints with permissions](../guides/authorization.md): declare permissions,
  check them with `@HasAuthority` and store roles.
- [Configure the filter chains](../guides/security-chains.md): the API chain, CORS,
  cross-site requests and the management port.

## Requests

- [Page through results](../guides/pagination.md): keyset pagination with an opaque
  cursor instead of page numbers.
- [Make a POST safe to retry](../guides/idempotency.md): run a retried request once with
  an `Idempotency-Key`.
- [Prevent lost updates with ETags](../guides/etag.md): stop one save from silently
  overwriting another.

## Time, events, ids

- [Get the time from the Clock](../guides/clock.md): take every timestamp from the
  injected `Clock`, so tests control time.
- [Publish events and make ids](../guides/domain-events-and-ids.md): give events a
  stable shape, derive the same id twice on purpose, and type your ids.

## Run it

- [Run the library's migrations](../guides/schema-migrations.md): create and upgrade the
  tables the libraries own.
- [Add metrics, traces, log context](../guides/observability.md): common metric tags, SLO
  buckets, traced methods and request context in logs.
- [Test your application](../testing.md): control time, mint real tokens and check your
  architecture in tests.
- [Deploy and operate](../operations.md): migrate as a job, lock down the management port
  and monitor the app.
- [Replace an auto-configured bean](../guides/overriding-beans.md): every library bean
  your own bean can replace.
- [Extend and tune](../advanced.md): plug in your own store, edge or error catalogue, and
  tune for many replicas.

## Next steps

- [Build your first endpoint](../getting-started.md): a running app before any of the
  tasks above.
- [Concepts](../concepts.md): what happens to a request, and every term defined once.
- [Configuration reference](../reference/configuration.md): every property the tasks
  above mention.
