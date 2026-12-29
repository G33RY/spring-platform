# Project agent memory

This file is the project's committed home for project-intrinsic agent knowledge: build,
test, release, architecture, and sharp-edge notes that should travel with the code.

## What this is

spring-platform is four small, independently published Kotlin / Spring Boot library
artifacts every backend project in this organisation consumes: `platform-core` (no
Spring dependency), `platform-web`, `platform-security`, `platform-observability`. Full
design rationale: [`docs/adr/0001-design.md`](docs/adr/0001-design.md). The
tenant-agnostic design rule (the one rule that shapes every artifact): see
[`docs/tenancy.md`](docs/tenancy.md). User-facing usage: [`README.md`](README.md). Full
developer documentation (a guide per feature, config/API/schema reference, operations,
testing, troubleshooting): [`docs/index.md`](docs/index.md).

This repository's build, quality, and publishing conventions (`build-logic/` shape,
detekt/ktlint/locking setup, CI/publish workflow structure, clock discipline) were
originally copied from the sibling durable-tasks repository. That is their origin, not
a dependency: nothing here uses durable-tasks, and the conventions are maintained and
explained in this file.

## Documentation is part of the change

Any change to public API, behaviour, `@ConfigurationProperties`, schema, or version is
**incomplete** until every affected page under `docs/`, plus `README.md` and
`CHANGELOG.md`, is updated in the **same commit**. A PR that cannot name the pages it
updated — or state that none apply, and why — is not done.

This is enforced mechanically, not left to convention: `scripts/check-docs-current.py`
(wired into `./gradlew check` as `:checkDocsCurrent`, and into CI) asserts —

- the version in `README.md`'s badge matches every `hu.gergoimre.platform:<artifact>:X.Y.Z`
  dependency-coordinate mention across `docs/` and `README.md`, and no stale coordinate
  pin of this library survives a version bump;
- every public top-level Kotlin type declared under a module's `src/main` is named at
  least once under `docs/` — or listed in `scripts/check-docs-current-allowlist.txt`
  with a reason, for a type that is public purely because Spring requires it (no
  public method or property a consumer actually uses);
- every `@ConfigurationProperties` leaf property's full dotted path
  (`platform.web.idempotency.enabled`, not just the field name) appears in
  `docs/reference/configuration.md`.

Run it directly with `python3 scripts/check-docs-current.py` while iterating — it names
the exact file to edit for each failure. The Kotlin Backend Foundation guide — its
overview `docs/kotlin-backend-foundation.md` and its section pages under
`docs/backend-foundation/` — is the captain's own document and is out of scope for this
check and for library PRs generally.

## Layout

- `platform-core` — pure Kotlin, no Spring dependency at all (jackson-annotations only).
  The shared error contract (`ErrorType`, `PlatformException`), the shared authorization
  contract (`Permission`, `PrincipalKind`, `AppPrincipal`), `Money`/`CurrencyCode`
  (the Frankfurter v2 currency list)/`ExchangeRate` with the `Money` JDBC helpers, keyset
  `Cursor`, `DomainEvent`, `deterministicId`, and the `Identifier` JDBC helper. `Money`
  never rounds implicitly: every method that rounds to a caller-chosen precision takes a
  `RoundingMode` with no default.
- `platform-web` — `Problems`/`FrameworkExceptionHandler` (RFC 9457), Jackson defaults
  plus `MoneyJacksonModule` (`Money` as `{"amount":"…","currency":"…"}`),
  the `AppPrincipal` argument resolver, the Idempotency-Key filter (`IdempotencyStore`,
  `JdbcIdempotencyStore`), ETag helper. Owns and runs its own `idempotency_keys` schema
  migration (`hu.gergoimre.platform.web.schema`, DDL at
  `platform-web/src/main/resources/platform/web/schema/`) via an optional embedded
  Flyway instance — see `docs/guides/schema-migrations.md` for
  `platform.web.schema.management` and the sharp edges below.
- `platform-security` — the security edge (`ClaimsPrincipalConverter` and its
  Cloudflare Access / OIDC / local-dev implementations, selected by
  `platform.security.edge`), `PermissionRegistry`, `@HasAuthority`, the one API
  filter chain plus the management-port chain (`SecurityConfiguration`). That HTTP edge
  lives in `PlatformSecurityAutoConfiguration.ServletEdge`, servlet web applications
  only, so a non-web (migrate-only) run boots; method security stays unconditional. Ships
  `PlatformSecurityArchRules` in its `testFixtures`. Owns and runs its own
  `roles`/`role_permissions`/`user_roles` schema migration
  (`hu.gergoimre.platform.security.schema`, same design as `platform-web`'s, own
  `platform.security.schema.management` property and history table) via an optional
  embedded Flyway instance.
- `platform-observability` — the `Clock` bean (`PlatformClockAutoConfiguration`, its own
  `@AutoConfigureOrder(HIGHEST_PRECEDENCE)` auto-configuration so it registers before any
  other auto-configuration that conditionally depends on a `Clock`), common metric tags,
  HTTP SLO buckets, `ObservedAspect`, the request-context MDC filter
  (`RequestContextContributor`); ships `MutableClock` in its `testFixtures`.
- `examples/single-tenant`, `examples/multi-tenant` — runnable Spring Boot apps proving
  both shapes boot on the same libraries; `multi-tenant` is the worked example for
  [`docs/tenancy.md`](docs/tenancy.md).
- `build-logic/` — included build holding the convention plugins
  (`platform.kotlin-common-conventions`, `.quality-conventions`, `.spring-conventions`,
  `.publishing-conventions`). Change build behavior there, not by repeating config per
  module. `.publishing-conventions` publishes resolved versions (`versionMapping`), so a
  BOM-managed dependency still gets a `<version>` in the POM; its
  `verifyPomDependencyVersions` task, part of `check`, fails on any dependency without one.
- `gradle/libs.versions.toml` — the version catalog; single source of truth for
  dependency versions.
- `config/detekt/detekt.yml` — the shared detekt config, including the clock-discipline
  `ForbiddenMethodCall` rule (see below).

## Running things

- Full gate, same as CI: `./gradlew check` (compiles, detekt, ktlint via spotless, all
  tests), plus the CI-only steps listed in `.github/workflows/ci.yml`.
- One module: `./gradlew :platform-core:check`.
- One test class: `./gradlew :platform-core:test --tests "hu.gergoimre.platform.core.money.MoneyTest"`.
- Auto-fix formatting: `./gradlew spotlessApply`.
- **This host is memory-constrained (5.4 GB RAM, no swap)**: `gradle.properties` caps
  daemon/Kotlin-compiler heap deliberately (see that file for the current numbers:
  1536m heap / 512m metaspace daemon, 512m Kotlin daemon, `workers.max=1`,
  `parallel=false`, in-process Kotlin compilation). Run `./gradlew --stop` between a
  long compile phase and a long test phase, and never run two Gradle invocations at
  once.
- **Sharp edge — metaspace**: the original 256m `MaxMetaspaceSize` reproducibly threw
  `OutOfMemoryError: Metaspace` during detekt's type-resolution pass (`detektMain`);
  384m was the minimum found for that. After the full Boot 4.1.1 migration added many
  new module dependencies (`spring-boot-jdbc`, `-flyway`, `-security`, `-health`,
  `-webmvc-test`, `-resttestclient`, `-restclient`, `-aspectj`, plus Jackson 3) across
  all four modules, in-process Kotlin compilation (`kotlin.compiler.execution.strategy`)
  shares `org.gradle.jvmargs` heap and started throwing
  `OOMErrorException: Not enough memory to run compilation` at 768m heap, with a
  follow-on `OutOfMemoryError: Metaspace` at 384m during the same build. 1536m
  heap / 512m metaspace is the minimum found to make `./gradlew check` pass with the
  larger post-migration dependency graph. If OOMs recur after adding more modules or
  dependencies, raise both together, not just metaspace — the new pressure point is
  the in-process Kotlin compile worker, not just detekt.
- **Dependency verification**: `gradle/verification-metadata.xml` pins a SHA-256 for
  every artifact the build tree resolves, plugins and `build-logic` included; an
  artifact missing from it, or with another checksum, fails the build. After adding or
  upgrading a dependency or plugin, refresh it together with the lockfiles, in one run
  that resolves everything CI and the release resolve, **from an empty Gradle home**:
  `GRADLE_USER_HOME=$(mktemp -d -p ~/.cache) ./gradlew --write-verification-metadata sha256 check :dokkaGenerate publishAllPublicationsToStagingRepository`.
  With a warm cache Gradle never fetches some BOM `.module`/`.pom` files that a fresh CI
  runner downloads through the Plugin Portal, so they go unrecorded and CI fails with
  "Dependency verification failed for configuration 'classpath'". (Keep that home off
  `/tmp`, which is RAM-backed on this host.)
  Review the diff: a new checksum for a version that did not change is a red flag, never
  something to accept. `examples/invoicing` is a separate build and is not covered.
- **Colima/Testcontainers**: Testcontainers does not read the active Docker CLI context.
  Run Gradle with `DOCKER_HOST=unix://$HOME/.colima/default/docker.sock` and
  `TESTCONTAINERS_RYUK_DISABLED=true`; `docker info` succeeding is not sufficient.
- **Doc code samples**: any code sample in `docs/` that claims to be real (not
  explicitly illustrative) must be a literal excerpt of a file under `examples/` or a
  test, marked with `<!-- include: path[#Lx-Ly] -->` immediately before its fence.
  `python3 scripts/verify_doc_includes.py` (also run in CI) fails if the fenced content
  drifts from the cited source — when you change a file a doc excerpt cites, either the
  excerpt or the line-range in its marker needs updating too.
- **Doc callouts**: write notes and warnings in `docs/` as top-level GitHub alerts
  (`> [!NOTE]`, `> [!TIP]`, `> [!IMPORTANT]`, `> [!WARNING]`, `> [!CAUTION]`); the
  `scripts/mkdocs_github_alerts.py` hook shows them as boxes on the site (test:
  `python3 scripts/test_mkdocs_github_alerts.py`). Never put one inside a list or table,
  or around an include-marked code sample: the marker must sit directly before its fence.
- **Doc tables**: the `scripts/mkdocs_table_code_breaks.py` hook adds `<wbr>` break
  points to inline code in table cells (after `.`, `(`, `,`, `=`, `_`, `/`, `|` and at
  camelCase boundaries), and `extra.css` stops mid-word breaks there (test:
  `python3 scripts/test_mkdocs_table_code_breaks.py`). It never touches `<pre>`.
- **Doc diagrams**: Material draws Mermaid in a closed shadow root, so CSS reaches only the
  host and the `--md-mermaid-*` variables. The `scripts/mkdocs_diagram_scroll.py` hook
  wraps each diagram in `.sp-diagram`, which `extra.css` scrolls sideways on phones
  (test: `python3 scripts/test_mkdocs_diagram_scroll.py`). Mermaid's hard-coded section
  label and arrowhead colours are replaced by `docs/javascripts/diagram-colours.js`, which
  wraps `mermaid.initialize`; recheck both schemes after a Material image bump.

## The clock rule

No `Instant.now()` (or `LocalDate.now()`, `System.currentTimeMillis()`,
`Clock.systemUTC()`, etc. — the full forbidden list is in
`config/detekt/detekt.yml`) anywhere in main source, ever. Every timestamp comes from an
injected `java.time.Clock` bean (`platform-observability`'s `PlatformClockAutoConfiguration`).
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

**The RLS recipe in `docs/tenancy.md`/`docs/backend-foundation/12-multi-tenant.md` has two
sharp edges worth knowing before touching either doc**: `set_config(..., true)` is
transaction-local, so every tenant-scoped access needs an explicit transaction
(session scope, `is_local => false`, looks like a fix but leaks a tenant across a
pooled connection — never suggest it); and RLS policies must use strict
`current_setting`, never `missing_ok`, or a missing tenant silently returns zero rows
instead of throwing. There is no shipped tenancy code in the platform modules
(`examples/multi-tenant` is in-memory, no Postgres/RLS/jOOQ) — this is a docs-only
recipe, not something a test in this repo currently exercises.

## Sharp edges

- **`MockMvcBuilders.standaloneSetup(...).setControllerAdvice(...)` combined with
  `.setMessageConverters(...)` silently breaks exception handling** if the `JsonMapper`
  passed to that converter is missing the Kotlin module — `ExceptionHandlerExceptionResolver`
  invokes the matched handler, then fails to *write* the response body, catches that
  write failure internally, and rethrows the ORIGINAL exception, so the failure looks
  exactly like "the advice never matched", not like a serialization gap. See
  [`docs/troubleshooting.md`](docs/troubleshooting.md#frameworkexceptionhandler-seems-to-never-match-in-a-standalone-mockmvc-test)
  for the fix.
- **jackson-module-kotlin's missing-required-parameter detection does not fire for
  Kotlin primitive types** (`Int`, `Long`, `Boolean`, `Double`, ...) — a missing `Int`
  constructor argument just deserializes as `0` with no exception, even with
  `KotlinFeature.StrictNullChecks` enabled, because a missing primitive has no
  Jackson-observable "absent" state the way a missing reference type does. Use a
  reference-type field (`String`, a nullable-in-Java wrapper, another object) when
  testing the "missing Kotlin field" translation path in `FrameworkExceptionHandler`.
- A `--` SQL comment containing a literal `;` (e.g. "records; not maintained...") breaks
  any naive `sqlText.split(";")` DDL-loading in a test — the fragment after that `;` is
  sent as SQL. Keep schema-file comments semicolon-free.
- **`@ConditionalOnMissingBean` must be scoped by bean *name*, not by return type, for
  any bean whose type is shared across modules** (`jakarta.servlet.Filter` is the
  recurring case: `platform-web`'s `idempotencyKeyFilter` and
  `platform-observability`'s `requestContextMdcFilter` are both typed `Filter`).
  Type-scoping means whichever bean sorts first alphabetically silently prevents the
  other from ever registering when both modules are on the classpath together — the
  normal case for a real consumer. Always write
  `@ConditionalOnMissingBean(name = ["theBeanMethodName"])` for these.
- **A bean whose constructor takes `ObjectProvider<T>` still needs `T` loadable on
  every consumer's classpath**, not just the classpath of the module that declares the
  bean — Spring's bean-type-deduction reflection resolves the full generic signature
  at context-startup, before the `ObjectProvider` is ever asked whether a bean exists.
  `platform-web`'s `Problems` takes `ObjectProvider<io.micrometer.tracing.Tracer>`, so
  `micrometer-tracing` must be an `api` (not `compileOnly`) dependency of
  `platform-web` — otherwise any consumer that doesn't independently depend on
  micrometer-tracing fails to boot with `BeanTypeDeductionException`, even though the
  `Tracer` bean itself is genuinely optional at runtime.
- **`EndpointRequest.to(vararg endpoints)` called with an EMPTY array does not mean
  "match nothing" — it means "match every mapped endpoint path"** (`EndpointRequestMatcher`
  falls back to `PathMappedEndpoints.getAllPaths()` whenever its `includes` list is
  empty). A configurable allow-list (`platform-security`'s
  `platform.security.management.permitted-endpoints`, see `SecurityConfiguration.managementChain`)
  must special-case the empty-list configuration with its own never-match
  `RequestMatcher { false }` instead of handing an empty array to `EndpointRequest.to`.
- **A `List<String>` `@ConfigurationProperties` field bound from a property-source
  string of `""` (constructor/data-class binding) resolves back to the constructor's
  default value, not an empty list** — Spring's aggregate binder treats a zero-element
  binding result as "nothing bound". To exercise a genuinely empty configured list in a
  test, override the properties bean directly (`@Bean @Primary fun somePropertiesBean()
  = SomeProperties(list = emptyList())`) rather than setting the property string empty.
- **Spring Boot Actuator registers a second `RequestMappingHandlerMapping` bean**
  (`controllerEndpointHandlerMapping`, for `@ControllerEndpoint` support) whenever
  actuator is on the classpath, breaking unqualified `RequestMappingHandlerMapping`
  injection anywhere it's used to introspect `@RequestMapping` endpoints (both
  `platform-web`'s `idempotencyKeyFilter` and `platform-security`'s
  `PermissionRegistry` do this, to find declared authorities/idempotency
  requirements). Inject with `@Qualifier("requestMappingHandlerMapping")`.
- **`@ConditionalOnBean(SomeType::class)` on an `@AutoConfiguration` bean is evaluated
  against whatever is registered when THAT auto-configuration class is processed, not
  against the final context** — with no `@AutoConfigureAfter` pointing at whichever
  auto-configuration creates `SomeType`, the condition can run first and always see
  nothing. `platform-web`'s `jdbcIdempotencyStore` (`@ConditionalOnBean(JdbcTemplate::class)`)
  needs `@AutoConfigureAfter(DataSourceAutoConfiguration::class, JdbcTemplateAutoConfiguration::class)`
  on `PlatformWebAutoConfiguration` for this reason. When adding a new
  `@ConditionalOnBean` to any module's auto-configuration, check whether the bean it
  depends on comes from another auto-configuration and add the matching
  `@AutoConfigureAfter` — test with the real producing auto-configuration in the
  `ApplicationContextRunner`, not a bean supplied directly in test config, or the
  ordering bug goes unnoticed (see `platform-web`'s
  `IdempotencyAutoConfigurationOrderingTest` vs. `PlatformWebAutoConfigurationTest`).
- **`DataSourceAutoConfiguration`'s `PooledDataSourceCondition` needs a connection-pool
  implementation (HikariCP, Tomcat, dbcp2, or Oracle UCP) on the classpath** to build a
  `DataSource` from `spring.datasource.*` properties — `platform-web` depends on plain
  `spring-jdbc`, not `spring-boot-starter-jdbc`, so it doesn't pull one in transitively.
  A test that drives `DataSourceAutoConfiguration` directly (rather than supplying its
  own `JdbcTemplate`/`DataSource` bean) needs `testImplementation(libs.hikaricp)`.
- **`Flyway.validate()` throws on a PENDING migration by default, before your own check
  ever runs, and its message never names your property** — `flyway.info().pending()`
  must be checked (and a clear message naming the property raised) BEFORE calling
  `flyway.validate()`, not after, in `PlatformWebSchemaInitializer`/
  `PlatformSecuritySchemaInitializer`'s `validate` mode.
- **A test migration file versioned `V1__...` silently never runs against a Flyway
  instance configured with `baselineOnMigrate(true)`** if nothing else sets
  `baselineVersion` — Flyway's own default baseline version is `"1"`, so baselining
  treats a same-numbered `V1` as already covered and skips it with no error. Both
  `PlatformWebSchemaOrderingTest` and `PlatformSecuritySchemaOrderingTest`'s synthetic
  application-owned migration files are named `V2__...` for this reason, even though
  nothing else in that test uses `V1`.
- **The moment `flyway-core` is on ANY module's test classpath, Boot's own
  `FlywayAutoConfiguration` auto-activates for every `@EnableAutoConfiguration` test
  that supplies a `DataSource` bean** — including pre-existing `platform-security`
  tests (`PlatformSecurityIntegrationTest`, `ManagementChain*EndpointsTest`) that seed
  their schema by hand via raw SQL and never intended to touch Flyway. Boot's app-level
  Flyway then fails with "Found non-empty schema... but no schema history table"
  against that hand-seeded schema. Fix at the test, not the library: add
  `spring.flyway.enabled=false` (and `platform.web.schema.management=none` /
  `platform.security.schema.management=none`) to any test that manages its own schema.
- **A consuming application that runs its OWN Flyway against the same database as
  platform-web's/platform-security's schema needs `spring.flyway.baseline-on-migrate=true`
  itself** — from the app's Flyway instance's point of view (its own, separate history
  table), the schema is "non-empty with no history table" the first time it runs,
  because the library tables were created by a different Flyway instance entirely. See
  `PlatformWebSchemaOrderingTest`/`PlatformSecuritySchemaOrderingTest` and README.
- **Re-binding a nested `@ConfigurationProperties` value from an environment property
  onto an ALREADY-CONSTRUCTED bean (e.g. a test's `@Bean @Primary fun
  platformSecurityProperties()` override) throws `IllegalStateException: No setter
  found for property` the moment any environment key exists under that nested prefix**
  — `ConfigurationPropertiesBindingPostProcessor` falls back to JavaBean (setter-based)
  binding for a bean it didn't construct itself, and a Kotlin data class's nested `val`
  aggregate has none. `ManagementChainEmptyEndpointsTest` sets its `schema` field
  directly in the constructor call instead of via `@TestPropertySource` for this
  reason. A plain top-level scalar `val` (e.g. `edge`) is silently tolerated the same
  way; only a nested aggregate throws.
- **Two `@AutoConfiguration` classes' companion-object static `@Bean` factory methods
  must have distinct names across modules**, even when each returns a
  module-specific `BeanFactoryPostProcessor` type — `platform-web`'s and
  `platform-security`'s schema-ordering post-processor beans are named
  `webSchemaOrdering`/`securitySchemaOrdering` (not a shared generic name) because a
  real consumer loads both auto-configurations together, and two bean *definitions*
  with the same name is a hard `BeanDefinitionOverrideException`, not a silent merge.
- **spotless/ktlint (140 columns, no `.editorconfig`) and detekt `MaxLineLength` (120)
  disagree**: `spotlessApply` re-joins a wrapped signature or turns a block body back into
  one expression-body line up to 140 characters, which detekt then rejects. Shorten
  names instead of re-wrapping.
- detekt's `MagicNumber` rule fires on every numeric literal in an enum constant's
  argument list by default; `config/detekt/detekt.yml`'s `style.MagicNumber.ignoreEnums:
  true` exempts enum constant declarations specifically (not arithmetic elsewhere) —
  reach for this instead of scattering `@Suppress("MagicNumber")` when adding another
  data-table enum like `CurrencyCode`.
- **Boot 4 split `spring-boot-actuator-autoconfigure`'s monolithic jar into many small
  per-domain artifacts, several of which are silent at compile time and only fail at
  runtime.** Every module that touches actuator directly (not just via
  `spring-boot-starter-actuator`) must declare these itself: `spring-boot-jdbc`
  (`DataSourceAutoConfiguration`/`JdbcTemplateAutoConfiguration`), `spring-boot-flyway`
  (`FlywayAutoConfiguration`), `spring-boot-security`
  (`EndpointRequest`, at `org.springframework.boot.security.autoconfigure.actuate.web.servlet`),
  and — the dangerous one — **`spring-boot-health`**: without it,
  `HealthEndpointAutoConfiguration` never runs, `/actuator/health` is never web-mapped,
  and `EndpointRequest.toAnyEndpoint()` then *correctly* never matches it, so
  `SecurityConfiguration.managementChain` 401s a request that should be `permitAll`'d —
  a genuine functional regression with no compile error, only caught by running
  `PlatformSecurityIntegrationTest`'s `the management chain permits an explicitly
  allowed probe with no authentication` test. If a management-chain test starts 401ing
  after a Boot dependency bump, check this first.
- Test-only Boot 4 relocations that also silently compile-fail or misbehave:
  `AutoConfigureMockMvc` moved to `org.springframework.boot.webmvc.test.autoconfigure`
  (artifact `spring-boot-webmvc-test`). HTTP tests against a `RANDOM_PORT` server use
  `RestTestClient` (Spring Framework 7, `org.springframework.test.web.servlet.client`)
  via `@AutoConfigureRestTestClient` (artifact `spring-boot-resttestclient`) — nothing
  is auto-registered for `RANDOM_PORT` without that annotation. `TestRestTemplate` and
  `@AutoConfigureTestRestTemplate` are deprecated since Boot 4.2, so with
  `allWarningsAsErrors` they no longer compile here. `RestTestClient` does not throw on
  4xx/5xx; `.exchange().returnResult<String>()` gives `status`/`responseHeaders`/
  `responseBody` for AssertJ assertions.
- `org.springframework.boot:spring-boot-starter-aop` was renamed
  `spring-boot-starter-aspectj` in Boot 4.
- Spring Security 7's `Jwt.getClaimAsString()` return type is nullable now (was a
  Kotlin platform type before); a call guarded by `jwt.hasClaim(...)` still needs
  `requireNotNull(...)` around it to compile.
- Spring Framework 7's `HttpStatus.valueOf(422)` resolves to the enum constant
  `UNPROCESSABLE_CONTENT`, not `UNPROCESSABLE_ENTITY` — they are `!=` each other, so an
  assertion against the old constant never equals a real 422 response's status. Since
  Framework 7.1 `UNPROCESSABLE_ENTITY` is also deprecated; use `UNPROCESSABLE_CONTENT`.
- Kotlin 2.5 warns ("Unused return value ... coerced to 'Unit'") when a lambda typed as
  returning `Unit` discards a value, e.g. `assertThatThrownBy { a < b }`, and
  `allWarningsAsErrors` makes that fatal. Write `assertThatThrownBy { val _ = a < b }`.
- **Version sweep findings (2026-12, Boot 4.2.1 baseline):**
  - `spring-boot-dependencies` is a plain Maven BOM (no Gradle module metadata), so its
    `kotlin.version` (2.4.21 in Boot 4.2.1) is an ordinary, non-strict constraint: the
    Kotlin Gradle plugin's own `kotlin-stdlib` dependency at the catalog's `kotlin`
    version wins. It does NOT win for `kotlin-reflect`, which only arrives transitively
    (jackson-module-kotlin, mockk) and so stays on Boot's version. That is why
    `platform.kotlin-common-conventions` imports `kotlin-bom` at the catalog version.
    Check alignment with `./gradlew :<module>:dependencyInsight --dependency
    org.jetbrains.kotlin:kotlin-reflect --configuration testRuntimeClasspath`.
  - Jackson stays on what Boot manages (3.1.9 in Boot 4.2.1), not the newer 3.2/3.3
    lines. `spring-boot-dependencies` imports `tools.jackson:jackson-bom`, whose POM pins
    every Jackson module to one release, and `spring-boot-jackson` is built against it.
    Going past Boot's Jackson would mean replacing that BOM import in
    `platform.spring-conventions`, not editing the catalog.
    `jacksonAnnotations` follows the 2.x scheme that `jackson-bom` pins (2.21).
  - `micrometer`/`postgresql`/`hikaricp`/`testcontainers`/`snakeyaml`/`slf4j` are set
    to the versions Boot manages. Boot's constraint is a floor, not a cap: a higher
    catalog version would win.
  - detekt stays on **1.23.8**, the latest stable release. detekt 2.x
    (`dev.detekt`) has only alpha releases so far. 1.23.8 runs on its own embedded
    Kotlin 2.0.21 compiler (the `detekt` configuration), separate from the project's
    Kotlin. Type resolution still works on Kotlin 2.5 code: a deliberate
    `Instant.now()` in `src/main` fails `detektMain` with `ForbiddenMethodCall`. Re-run
    that probe after any Kotlin bump. Its Gradle plugin uses
    `ReportingExtension.file(String)` and `Configuration.setVisible`, which Gradle 9.9
    reports as deprecated (removal in Gradle 10/11). Gradle 10 therefore needs detekt
    2.x: plugin id `dev.detekt`, the `dev.detekt.gradle.Detekt` task type, and a config
    migration.
  - **`./gradlew <module>:dependencies --configuration <name> --write-locks` is
    unreliable for refreshing a subset of configurations** — Gradle treats the task as
    up-to-date/cached across repeated invocations in ways that silently skip
    re-resolving configurations other than the first one touched per daemon lifetime,
    even across `--stop`/fresh-daemon runs, and even leaves previously-locked
    coordinates (e.g. `testcontainers-bom`) out of the file entirely if the lockfile
    didn't already contain a line for them. The reliable sequence: ensure the
    `gradle.lockfile` already has content (restore from git if empty/deleted — a fresh
    empty lockfile changes which configurations get written at all), then run
    `./gradlew :modA:dependencies :modB:dependencies ... --write-locks --rerun-tasks`
    (no `--configuration` filter) across every affected module in ONE invocation.
    Verify with `grep` afterward; don't trust "BUILD SUCCESSFUL" alone.
- **`runCatching { ... }` wrapping a Java method declared `throws SomeCheckedException`
  can make detekt's type-resolution pass (`detektMain`, not the faster non-type-resolved
  `detekt` task run by `spotlessCheck`-adjacent commands) report `UnreachableCode` on
  every statement AFTER the `runCatching` call** — seen wrapping nimbus-jose-jwt's
  `JWT.getJWTClaimsSet()` (`throws ParseException`) in `CompositeJwtDecoder`. A plain
  `try { ... } catch (ex: SomeCheckedException) { ... }` around the same call does not
  trigger it. If `./gradlew :platform-security:check` (or any module's `:check`) fails
  `detektMain` with `UnreachableCode` on code that plainly does execute, look first for a
  `runCatching` around a call into Java that declares a checked exception, and replace it
  with an explicit `try`/`catch`.

## Maintaining this file

Keep this file for knowledge useful to almost every future agent session in this
project. Do not repeat what the codebase already shows; point to the authoritative
file or command instead. Prefer rewriting or pruning existing entries over appending
new ones. When updating this file, preserve this bar for all agents and keep entries
concise.
