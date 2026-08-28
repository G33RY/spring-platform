# Project agent memory

This file is the project's committed home for project-intrinsic agent knowledge: build,
test, release, architecture, and sharp-edge notes that should travel with the code.

## What this is

spring-platform is four small, independently published Kotlin / Spring Boot library
artifacts every backend project in this organisation consumes: `platform-core` (no
Spring dependency), `platform-web`, `platform-security`, `platform-observability`. Full
design rationale: [`docs/adr/0001-design.md`](docs/adr/0001-design.md). The
tenant-agnostic design rule (the one rule that shapes every artifact): see
[`docs/tenancy.md`](docs/tenancy.md). User-facing usage: [`README.md`](README.md).

This repository's build, quality, and publishing conventions deliberately mirror its
sibling library [`durable-tasks`](https://github.com/G33RY/durable-tasks) — same
`build-logic/` shape, same detekt/ktlint/locking setup, same CI/publish workflow
structure, same clock discipline. When in doubt about a build-logic decision not
explained below, that repository's `AGENTS.md` is the other half of the story.

## Layout

- `platform-core` — pure Kotlin, no Spring dependency at all (jackson-annotations only).
  The shared error contract (`ErrorType`, `PlatformException`), the shared authorization
  contract (`Permission`, `PrincipalKind`, `AppPrincipal`), `Money`, keyset `Cursor`,
  `DomainEvent`, `deterministicId`, and the `Identifier` JDBC helper.
- `platform-web` — Problem+JSON error rendering, Jackson defaults, the Idempotency-Key
  filter, ETag helper. *(added in a follow-up PR)*
- `platform-security` — the security edge, `PermissionRegistry`, the API + management
  filter chains. *(added in a follow-up PR)*
- `platform-observability` — the `Clock` bean, metrics, the MDC logging filter.
  *(added in a follow-up PR)*
- `examples/single-tenant`, `examples/multi-tenant` — runnable Spring Boot apps proving
  both shapes boot on the same libraries. *(added in a follow-up PR)*
- `build-logic/` — included build holding the convention plugins
  (`platform.kotlin-common-conventions`, `.quality-conventions`, `.spring-conventions`,
  `.publishing-conventions`). Change build behavior there, not by repeating config per
  module.
- `gradle/libs.versions.toml` — the version catalog; single source of truth for
  dependency versions.
- `config/detekt/detekt.yml` — the shared detekt config, including the clock-discipline
  `ForbiddenMethodCall` rule (see below).

## Running things

- Full gate, same as CI: `./gradlew check` (compiles, detekt, ktlint via spotless, all
  tests).
- One module: `./gradlew :platform-core:check`.
- One test class: `./gradlew :platform-core:test --tests "com.g33ry.platform.core.money.MoneyTest"`.
- Auto-fix formatting: `./gradlew spotlessApply`.
- **This host is memory-constrained (5.4 GB RAM, no swap)**: `gradle.properties` caps
  daemon/Kotlin-compiler heap deliberately (see that file for the current numbers:
  768m heap / 384m metaspace daemon, 512m Kotlin daemon, `workers.max=1`,
  `parallel=false`, in-process Kotlin compilation). Run `./gradlew --stop` between a
  long compile phase and a long test phase, and never run two Gradle invocations at
  once — this is tighter than durable-tasks' own settings (which were raised after an
  OOM there), so don't casually copy that repo's numbers back in.
- **Sharp edge — metaspace**: the original 256m `MaxMetaspaceSize` reproducibly threw
  `OutOfMemoryError: Metaspace` during detekt's type-resolution pass (`detektMain`);
  384m is the minimum found to make `./gradlew check` pass. Heap stays at 768m. If
  detekt OOMs again after adding modules, raise metaspace first, not heap.

## The clock rule

No `Instant.now()` (or `LocalDate.now()`, `System.currentTimeMillis()`,
`Clock.systemUTC()`, etc. — the full forbidden list is in
`config/detekt/detekt.yml`) anywhere in main source, ever. Every timestamp comes from an
injected `java.time.Clock` bean (`platform-observability`'s `ClockConfiguration`).
Enforced two independent ways in every module — a `ClockDisciplineTest` (ArchUnit,
compiled bytecode) and detekt's `ForbiddenMethodCall` (type resolution, `detektMain`
only) — with a `GateAlignmentTest` in `platform-core` proving the two lists agree.

## The tenancy rule

No `tenantId` field, no `TenantId` type, anywhere in library `src/main`. `AppPrincipal`
carries an opaque `attributes: Map<String, String>` instead; a multi-tenant *project*
(not this library) defines `val AppPrincipal.tenantId get() = TenantId(attributes.getValue("tenant"))`
on top. Before every PR, grep `src/main` of every artifact for `tenant` — the only
allowed hits are KDoc describing this pattern. See
[`docs/tenancy.md`](docs/tenancy.md) for the full write-up.

## Maintaining this file

Keep this file for knowledge useful to almost every future agent session in this
project. Do not repeat what the codebase already shows; point to the authoritative
file or command instead. Prefer rewriting or pruning existing entries over appending
new ones. When updating this file, preserve this bar for all agents and keep entries
concise.
