# 0001 — spring-platform design

## Status

Accepted.

## Context

Every backend project in this organisation re-solves the same handful of problems:
how to authenticate a caller and turn a verified claim into a principal, how to shape
an error response, how to make a `POST` safely retryable, how to log and trace a
request, what "now" means in a test. Solving them per-project produces four to six
slightly different answers, each with its own bugs, and no shared vocabulary between
services.

spring-platform centralizes those answers as four small, independently versioned
library artifacts, published to Maven Central under group `hu.gergoimre.platform`, so
every project depends on the same `AppPrincipal`, the same error shape, the same
idempotency semantics — without every project being forced into the same *tenancy*
model, which does genuinely vary project to project.

## Decision

### Four artifacts, not one

- **`platform-core`** — pure Kotlin, no Spring dependency. The shared contracts
  every other module (and every consuming project) depends on: `ErrorType` /
  `PlatformException`, `Permission` / `PrincipalKind` / `AppPrincipal`, `Money`, a
  keyset `Cursor`, `DomainEvent`, `deterministicId`, and an `Identifier` JDBC helper.
  No Spring dependency means it's cheap to depend on from anywhere — a batch job, a
  CLI, a non-Spring service — and it can never accidentally pull in web or security
  concerns.
- **`platform-web`** — RFC 9457 `Problems` / `FrameworkExceptionHandler`, Jackson
  defaults, the `Idempotency-Key` filter, an ETag helper. Depends on `platform-core`
  only.
- **`platform-security`** — the security edge (`ClaimsPrincipalConverter` and its
  Cloudflare Access / OIDC / local-dev implementations), `PermissionRegistry`,
  `@HasAuthority`, the one API chain plus the management-port chain. Depends on
  `platform-core` and `platform-web` (its error handlers render `Problems`).
- **`platform-observability`** — the injected `Clock` bean, common metric tags, the
  request-context MDC filter. Depends on `platform-core` only; `platform-web` and
  `platform-security` both consume it but it doesn't need to know about them.

Each is independently versioned and published on its own tag — a project that only
needs `platform-core` and `platform-observability` (a worker with no HTTP surface,
say) never pulls in Spring Security or a servlet API transitively. Until 1.0.0 there was
deliberately no BOM, to keep upgrades explicit. 1.0.0 adds `platform-bom`: the modules
are released together with one version anyway, and a BOM only constrains versions, so it
pulls in nothing a project did not ask for.

### Tenant-agnostic by construction

The one rule that shapes every artifact: no `tenantId` field, no `TenantId` type,
anywhere in library `src/main`. `AppPrincipal` carries an opaque
`attributes: Map<String, String>` instead of a tenant field, and every module that
needs per-request context beyond the principal (the MDC filter's
`RequestContextContributor`, for instance) exposes an extension seam rather than a
built-in tenant key. See [`docs/tenancy.md`](../tenancy.md) for the full rationale
and the worked example in `examples/multi-tenant`.

This was the hardest constraint to hold to consistently — it touched the design of `AppPrincipal`, the MDC filter, and
the roles schema — and is the one enforced by a grep gate on every PR rather than
left to reviewer memory.

### The security edge is a converter, not a decoder fork

Three deployment shapes (Cloudflare Access, generic OIDC, local dev) need three
different ways of turning a bearer token into a verified claim, but should produce
identical `AppPrincipal` handling everywhere downstream. Rather than three parallel
`SecurityFilterChain`s, there is **one** API chain and **one** management chain
(`SecurityConfiguration`); what varies per edge is only which
`Converter<Jwt, AbstractAuthenticationToken>` bean is active
(`ClaimsPrincipalConverter` and its overrides), selected by
`platform.security.edge`.

`EdgeConfigurationGuard` refuses to boot with a missing, unrecognized, or (outside
`local`/`test` profiles) `local` edge value, so a misconfigured deployment fails loudly
at startup instead of silently accepting unverified tokens. `PlatformSecurityArchRules` (published as a test fixture so
consuming projects can run it too) enforces structurally that JWT-shaped types never
leak past the edge package and that `@PreAuthorize` is never used directly outside
`@HasAuthority`.

### Errors are RFC 9457, always

`Problems`/`FrameworkExceptionHandler` render every error — validation, missing
Kotlin fields, `ErrorResponseException`, 401/403, and an unhandled 500 — as a
`ProblemDetail` with `code`/`traceId`/`timestamp`, never a bespoke shape, and never
leak an internal exception message on the 500 path. A `PlatformException` hierarchy
in `platform-core` lets application code raise a typed, mapped error without a
dependency on `platform-web` at the point the exception is thrown.

### Idempotency is a filter, not a client convention

`IdempotencyKeyFilter` (with a JDBC-backed `IdempotencyStore`, DDL shipped as a
versioned resource rather than an owned migration — see the README for why) makes
`Idempotency-Key` handling a cross-cutting concern instead of something each
`POST` handler has to remember to implement.

It follows the IETF
`draft-ietf-httpapi-idempotency-key-header` shape: scoped to principal + endpoint,
insert-first to catch a concurrent duplicate as `409`, `422` on a payload mismatch
under the same key, replay of the original status, headers, and body (marked
`Idempotent-Replayed: true`) rather than just the body.

### Clock discipline

No `Instant.now()` (or any of the similar static "now" calls) anywhere in main
source. Every timestamp comes from an injected `java.time.Clock`
(`platform-observability`'s `PlatformClockAutoConfiguration`), enforced two independent ways —
detekt's `ForbiddenMethodCall` at type-resolution time and an ArchUnit test over
compiled bytecode — with a `GateAlignmentTest` proving the two enforcement
mechanisms agree on the same forbidden-call list. This is what makes `MutableClock`
(published in `platform-observability`'s `testFixtures`) usable for deterministic
tests everywhere downstream, including in consuming projects.

### House style taken from an earlier sibling repository

Build shape (Gradle Kotlin DSL multi-module, version catalog, `build-logic/`
convention plugins), quality gate (detekt + ktlint via Spotless, dependency locking),
and CI/publish workflow shape were originally copied from the sibling repository
`durable-tasks` rather than designed fresh. That is where the conventions came from,
not a dependency: spring-platform does not use it, and neither does an application
built on spring-platform. The conventions are maintained here on their own and
described in `AGENTS.md`.

## Consequences

- A project can adopt exactly the modules it needs; there is no all-or-nothing
  platform dependency.
- The tenancy rule means this library can never special-case a specific tenancy
  shape, even when it would be convenient for the majority case — every project pays
  a small (one extension property) integration cost in exchange for never being
  forced into someone else's tenancy model.
- One security chain per deployment (not one per edge type) means adding a fourth
  edge is a new `Converter` implementation plus a new `platform.security.edge` value,
  not a new chain to keep in sync with the other three.
- Independent module versioning means a consuming project's dependency block can grow
  stale per-module rather than all at once, which is a small ongoing coordination
  cost this organisation accepts in exchange for not forcing a lockstep release train
  across every consumer.

## Alternatives considered

- **A single `platform` artifact.** Rejected: forces every consumer onto Spring
  Security and a servlet API even when they need only `platform-core` or
  `platform-observability`.
- **A `tenantId` field on `AppPrincipal`, nullable for single-tenant projects.**
  Rejected: a nullable field a majority of consumers always leave null is worse than
  no field, and it commits the library to one shape of tenancy (a single flat id)
  that doesn't fit every project (some are scoped by tenant *and* region, for
  instance).
- **Per-edge `SecurityFilterChain`s.** Rejected: three chains that must independently
  stay correct is a larger maintenance surface than one chain with a swappable
  converter, and it invites drift between edges over time.

## Next steps

- [Concepts](../concepts.md): the request pipeline these decisions produce.
- [FAQ](../faq.md): shorter answers to "why doesn't this library do X".
- [Build a multi-tenant app](../tenancy.md): the tenant-agnostic rule applied.
