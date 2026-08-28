# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project intends to follow [Semantic Versioning](https://semver.org/)
once the first tagged release ships.

## [Unreleased]

### Added

- `platform-core`: the shared error contract (`ErrorType`, `PlatformException`), the
  shared authorization contract (`Permission`, `PrincipalKind`, `AppPrincipal` with its
  `attribute`/`requireAttribute` tenant-agnostic helpers and masked `toString`),
  `Money` (same-currency arithmetic only), `Cursor`/`CursorCodec` (HMAC-signed keyset
  pagination with a key-rotation seam), `DomainEvent`, `deterministicId`, and the
  `Identifier` JDBC read/write helper for id value classes. No Spring dependency.
- Clock discipline enforced two ways in every module: detekt's `ForbiddenMethodCall`
  (type resolution, main sources) and an ArchUnit test over compiled bytecode, with a
  `GateAlignmentTest` proving the two gates forbid identical signatures.
- Repository skeleton: Gradle Kotlin DSL multi-module build, `build-logic/` convention
  plugins (`platform.kotlin-common-conventions`, `.quality-conventions`,
  `.spring-conventions`, `.publishing-conventions`), a shared version catalog,
  dependency locking, detekt + ktlint (via Spotless), and CI (`ci.yml`) / publish
  (`publish.yml`, on `v*` tags to GitHub Packages) workflows.
- `platform-web`: `Problems` (RFC 9457 `ProblemDetail` with `code`/`traceId`/`timestamp`
  from an injected `Clock`), the three-tier `FrameworkExceptionHandler` (validation,
  Kotlin missing-field translation via `MismatchedInputException`, `ErrorResponseException`
  pass-through, 401/403 rendered directly, catch-all 500 with no leakage), an
  auto-configured Jackson customizer (non-null, ISO dates, tolerant reader), the
  `AppPrincipal` `HandlerMethodArgumentResolver`, an `Idempotency-Key` filter (IETF
  draft semantics: scoped to principal+endpoint, insert-first, 409 in-progress, 422
  payload mismatch, 400 missing-when-required via `@RequiresIdempotencyKey`, replay of
  status/headers/body marked `Idempotent-Replayed: true`, 24h default TTL with expired
  rows evicted lazily on the next attempt) with a `JdbcIdempotencyStore` and its DDL shipped as
  `platform/schema/V1__idempotency.sql`, and an `ETagSupport` helper for optimistic
  locking (409 on `If-Match` mismatch).
- `platform-observability`: the `Clock` bean (`ClockConfiguration`, `platform.clock=system`
  default), common metric tags and HTTP SLO histogram buckets, `ObservedAspect`
  auto-configuration, the request-context MDC filter with a pluggable
  `RequestContextContributor` seam (default contributor adds `principal.subject`
  only), and `MutableClock` published in this artifact's `testFixtures`.
