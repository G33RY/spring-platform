# Changelog

All notable changes to this project are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project intends to follow [Semantic Versioning](https://semver.org/)
once the first tagged release ships.

## [Unreleased]

### Documentation

- The API reference on the docs site (`/api/`) shows the latest release version instead
  of `0.0.0-SNAPSHOT`.

## [1.0.0] - 2026-12-29

### Added

- `hu.gergoimre.platform:platform-bom`: import it once and declare every module without a
  version.
- `examples/invoicing`: a complete service built only on the published artifacts, as a
  separate Gradle build. CI builds it against the artifacts each commit would publish.
- A documentation site (`mkdocs.yml`, Material for MkDocs, strict) and one aggregated KDoc
  reference (`./gradlew :dokkaGenerate`).
- `LICENSE` (Apache-2.0), `CONTRIBUTING.md`, `SECURITY.md`, and issue and pull request
  templates.

### Changed

- **Breaking**: the group and every package moved from `com.g33ry.platform` to
  `hu.gergoimre.platform`, a namespace verified on Maven Central. Change the dependency
  coordinates and the imports; nothing else changes.
- **Breaking**: releases are published to Maven Central, signed, with sources and KDoc
  jars, instead of GitHub Packages. Remove the `maven.pkg.github.com` repository and its
  credentials; `mavenCentral()` is enough.
- The artifacts are compiled to Java 21 bytecode (down from 25), so they run on Java 21
  or newer. The build itself still compiles and tests on JDK 25.
- The release workflow keeps the Central token and signing key in the `maven-central`
  GitHub environment, exposed only to the steps that sign and upload. It passes the
  version through the environment instead of expanding it inside the script, builds
  without the Gradle cache, and no longer has `packages: write`. Both workflows pin every
  action to a commit SHA. CI validates the Gradle wrapper jar, and the wrapper checks the
  distribution's SHA-256.
- The build verifies a SHA-256 for every dependency and plugin it resolves
  (`gradle/verification-metadata.xml`), so a tampered artifact fails the build instead of
  being compiled into a release.

### Fixed

- A `401` from platform-security's filter chain carries `WWW-Authenticate: Bearer`, as
  RFC 6750 asks. It has no `error` parameter, so a missing token, a bad one and a caller
  who is not provisioned still look the same.
- **Security, breaking**: `CursorCodec` refuses a current or previous key shorter than 32
  bytes with an `IllegalArgumentException` naming the key and its length. Before, any
  length was accepted: short keys made cursors easier to forge, and an empty key failed
  only on first use, as a `500`. The pagination guide now also says a cursor is bound to
  nothing but the key: no caller, endpoint or expiry.
- Documentation: Actuator's allow-listed endpoints (`prometheus` included) are public on
  the application's own port unless `management.server.port` is set; how to lock the
  origin to Cloudflare; that `principal.subject` in every log line is usually an email
  address, and how to drop it; that a 4xx `ResponseStatusException` reason reaches the
  client as written. The `permitted-endpoints` KDoc said other endpoints "require
  authentication"; they are denied.
- The `local`, `cloudflare` and `composite` edges judge a token's `exp` and `nbf` by the
  injected `Clock`. Before, they used the system clock while `LocalTokenMinter` stamped
  tokens with the injected one, so a test that froze time with `MutableClock` got `401`
  on every authenticated request.
- **Security**: a `@ModelAttribute` or query-object field whose value could not be
  converted (`abc` for a `UUID`) is reported in `violations` with the fixed message
  `"Value has the wrong type or format"`. Before, the response carried Spring's own text,
  which names Java types and repeats the caller's input.
- **Security**: a reactive (WebFlux) application with platform-security refuses to
  start, saying the library secures servlet applications only. Before, it started with
  none of the platform's edge or filter chains, on Spring Boot's default security, and
  nothing said so.
- **Security**: `*` in `platform.security.cors.allowed-origins` no longer makes every
  cross-site write pass the same-origin check (`csrf.same-origin`, on by default for the
  `cloudflare` and `composite` edges). CORS still lets any site read; a write from
  another site is a `403` again, and `*` counts as no origin configured. Before, with
  `*`, a cross-site form or `fetch` POST carrying the Access cookie went through.
- **Security, breaking**: with `platform.security.api.path-patterns` narrowed, the
  application refuses to start unless one of its own `SecurityFilterChain` beans matches
  every request. Before, any other chain satisfied the check, so a chain limited to
  `/spa/**` left every remaining path with no authentication and no security headers.
- **Security, breaking**: `MoneyJacksonModule` reads an `amount` only as a plain decimal
  with at most 18 digits before the point and 8 after (`MAX_INTEGER_DIGITS`,
  `MAX_FRACTION_DIGITS`). Anything else, including exponents, is a `400
  request.malformed` naming the field. Before, any text `BigDecimal` could parse was
  accepted, so a 40-byte amount such as `"1e20000000"` took about 30 seconds of CPU to
  add or scale, and `"1e999999999"` would have exhausted the heap when written back.
- **Security, breaking**: the `Idempotency-Key` filter fingerprints the whole request:
  method, path and query string as well as the body. Before, reusing a key on another
  URL with the same body (`POST /accounts/2/pay` after `/accounts/1/pay`) replayed the
  first response, and the second request never ran. It is now a `422`.
- **Security**: a keyed, non-multipart request body larger than the new
  `platform.web.idempotency.max-body-size` (default `1MB`) is answered `413`
  (`request.idempotency_payload_too_large`) before it is read. Before, the filter read
  any body fully into memory, so one large request could exhaust the heap.
- **Security, breaking**: requests without an `AppPrincipal` are no longer stored or
  replayed, and a stored key is scoped to the caller as `kind:subject` (a human and a
  service client with the same subject no longer share keys). Before, every
  unauthenticated caller shared the scope `anonymous`, so one could receive another's
  stored response. Rows stored by an earlier version no longer match and simply expire.
- **Security, breaking**: a replay repeats only the headers that describe the result
  (`Location`, `ETag`, `Last-Modified`, `Content-Location`, `Content-Language`,
  `Content-Disposition`, `Link`, `Retry-After`) plus the content type. Before, it
  repeated every header except a short denylist, duplicating CORS and security headers
  that the retry's own filters write again.
- An `Idempotency-Key` longer than 255 characters is a `400`
  (`request.idempotency_key_too_long`). Before, it reached the database's unique index,
  which rejects very long values with a `500`.
- A keyed `application/x-www-form-urlencoded` post reaches the controller with its
  fields. Before, the filter consumed the body, so `@RequestParam` found nothing.
- `IdempotencyKeyFilter` takes its TTL and the new body limit as one
  `PlatformWebProperties.Idempotency` argument.
- The `composite` edge answers an encrypted (JWE) or unsigned token with `401`. Before,
  an encrypted token threw a `NullPointerException` out of the filter chain (a `500`,
  no sign-in needed), and an unsigned one was passed to a per-issuer decoder before
  being rejected.
- **Security**: the `local` edge no longer ships a private signing key. It generates an
  RSA key in memory when the application starts, shared only by its decoder and
  `LocalTokenMinter`. Before, `platform/security/dev/local-edge.jwk.json` (private key
  included) was inside the published `platform-security` jar, so anyone could mint a
  token for any email that a deployment running `edge=local` accepted. Tokens minted
  before a restart are no longer accepted after it.
- A misconfigured edge (unset, unknown, or `local` outside the `local`/`test` profiles)
  now stops startup with `EdgeConfigurationGuard`'s message naming the property. Since
  0.10.1 it failed first with a generic missing-`Converter` error.
- The examples keep `edge: local` in `application-local.yml` and no longer set
  `spring.profiles.active` in `application.yml`; `bootRun` turns the `local` profile on.
  Copying an example's `application.yml` into a deployment no longer activates the local
  edge.
- **Security, breaking**: `platform.security.edge=oidc` now refuses to start unless
  `spring.security.oauth2.resourceserver.jwt.audiences` holds at least one non-blank
  value. Without it, Spring Boot's decoder never checked a token's `aud`, so a token the
  same identity provider issued to any other application was accepted. Set it to the
  audience your provider puts in tokens for this API.
- **Security**: the `composite` edge now rejects a Google identity token unless its
  `email_verified` claim is `true` (or the string `"true"`). Before, a token for an
  address the caller had not verified was accepted, and since `email` is the identity
  key, anyone could create a Google account showing someone else's address and sign in
  as that person.
- Token expiry (`exp`/`nbf`) is now checked against the injected `Clock` on the `local`,
  `cloudflare` and `composite` edges, the same clock `LocalTokenMinter` stamps tokens
  with. Before, it used the system clock, so any test that froze time with `MutableClock`
  got `401` for every authenticated request. Production behaviour is unchanged.
  `CloudflareAccessConfiguration` and `CompositeEdgeConfiguration` now take the `Clock`
  as a second constructor argument.

### Documentation

- The documentation is reorganised by what the reader wants to do. The site's tabs are
  Tutorial, How-to, Reference and Explanation, and the front page opens with a numbered
  start-here path above four cards. Long guides are split by task: `Money` into four
  pages, authentication into an overview plus one page per edge, authorization into
  permissions and [filter chains](docs/guides/security-chains.md). New pages:
  [`docs/tutorial/example-apps.md`](docs/tutorial/example-apps.md),
  [`docs/upgrading.md`](docs/upgrading.md) and
  [`docs/reference/error-responses.md`](docs/reference/error-responses.md). Every page
  ends with Next steps; notes and warnings are GitHub alerts, shown as coloured boxes on
  the site (`scripts/mkdocs_github_alerts.py`); the widest diagrams are split into small
  ones. The Kotlin Backend Foundation guide is an overview plus 14 pages under
  `docs/backend-foundation/`, read in order, with its code unchanged. Every existing page
  keeps its path.
- The Kotlin Backend Foundation guide targets spring-platform 1.0.0. A generated project
  resolves the libraries from Maven Central through `platform-bom` (no GitHub Packages
  repository, credentials or `packages: read`), logs `hu.gergoimre` at `DEBUG`, and is
  told that an unknown user gets `401`, not `403`. The guide also says when the
  application refuses to start (no OIDC audience; an API chain narrowed without a
  catch-all chain of its own) and lists what 1.0.0 adds to the contract: `max-body-size`,
  32-byte cursor keys, the `Money` JSON limits, idempotency only for signed-in callers,
  `email_verified` on the composite edge, and per-start local dev keys.
- On the site, inline code in a table cell wraps only at break points (after `.`, `(`,
  `,`, `=`, `_`, `/`, `|` and between camelCase words), never in the middle of a name
  (`scripts/mkdocs_table_code_breaks.py`). A table still wider than a phone screen fades
  at the edge that hides more columns.
- On the site, code blocks wrap long lines instead of scrolling sideways, and no line runs
  under the copy button. The copy button still copies the original lines.
- On a phone, a diagram keeps its desktop size and scrolls sideways in its own box
  (`scripts/mkdocs_diagram_scroll.py`), instead of shrinking to unreadable text.
- The How-to tab opens a new landing page, [`docs/how-to/index.md`](docs/how-to/index.md),
  that lists every task by group with a one-line description. The backend guide is called
  "Generate a new backend" in the menu, the page header and its title.
- [Make a POST safe to retry](docs/guides/idempotency.md) opens with a three-step quick
  answer: what the client sends, what you add to the endpoint, and what a replay returns.
- Each page of the backend guide (`docs/backend-foundation/`) opens with "Step N of 14"
  and one sentence on what it sets up. Its code and tables are unchanged.
- [Error responses](docs/reference/error-responses.md) and the failure diagram in
  [Concepts](docs/concepts.md) link to the real error body in
  [What the client receives](docs/guides/errors-and-problems.md#what-the-client-receives).
- In the dark scheme, diagram section labels (`[first time]`) and arrowheads are readable:
  `docs/javascripts/diagram-colours.js` gives them the theme's diagram colours instead of
  Mermaid's built-in black and dark grey.

## [0.10.1] - 2026-12-28

### Fixed

- The same-origin check (`SameOriginFilter`, `platform.security.csrf.same-origin`) no
  longer trusts the `Host` header when `platform.security.cors.allowed-origins` is set.
  For a browser that sends no `Sec-Fetch-Site`, an `Origin` now passes only if it is one
  of those configured origins. Before, an `Origin` matching the request's `Host` also
  passed, and behind a reverse proxy or tunnel that `Host` is the internal one, not the
  application's public address. List your public origin in `cors.allowed-origins`
  (behind a proxy, CORS already needed it there). With no origins configured, the
  request's own host and port are still the reference, now read as the servlet container
  reports them, so `server.forward-headers-strategy` is honoured. The check reads the
  origins exactly as CORS parses them: an element listing several, comma-separated
  (`["${BROWSER_ORIGINS}"]`), counts as each of them, and blank entries (an unset
  placeholder) count as none configured.
- A non-web run (`spring.main.web-application-type=none`, such as the migrate-as-job
  step in docs/operations.md) now starts. The security edge, both filter chains,
  `EdgeConfigurationGuard`, `PermissionRegistry`, the 401/403 handlers and the
  `Idempotency-Key` filter register only in a servlet web application; before, they
  failed for want of Spring MVC's handler mapping or a configured edge. `@HasAuthority`
  method security stays on in every application type, and the schema migrations still
  run.

## [0.10.0] - 2026-12-28

### Changed

- **Breaking**: the library now targets Spring Boot 4.2.1 (up from 4.1.1) and Kotlin
  2.5.0 (up from 2.3.21), and is compiled to Java 25 bytecode (up from 24), so it needs
  a Java 25 runtime. Through Boot 4.2.1 that means Spring Framework 7.1, Spring Security
  7.2, Jackson 3.1.9, Micrometer 1.18, HikariCP 7.1, Flyway 12.11 and PostgreSQL driver
  42.7.15. Applications still on Boot 4.1 should stay on 0.9.0.
- The published modules carry `org.jetbrains.kotlin:kotlin-bom:2.5.0` as a platform
  dependency, so `kotlin-reflect` resolves to the same version as `kotlin-stdlib` instead
  of Boot's older managed version.
- An idempotency payload mismatch is still `422`; the filter now names it with
  `HttpStatus.UNPROCESSABLE_CONTENT` (Spring Framework 7.1 deprecates
  `UNPROCESSABLE_ENTITY`). The response does not change.
- `Money` now serializes as `{"amount":"10.00","currency":"EUR"}` (an object with the
  amount as a string) wherever `platform-web` is on the classpath, through the new
  `platformMoneyJacksonModule` bean. Before, a `Money` returned directly was written as a
  bean with a numeric amount. This applies to everything Boot's `JsonMapper` writes,
  including JSON an application stores or hashes. A DTO carrying `amount: String` and
  `currency: CurrencyCode` has the same wire shape and can be replaced by `Money`;
  `platform.web.json.money.enabled=false` keeps the old shape.
- `CurrencyMismatchException` exposes `left` and `right` and takes an optional message.
- **Breaking**: the scalar `platform.clock` property is replaced by
  `platform.clock.zone` (a `ZoneId`, default `UTC`; `PlatformClockProperties`). The
  default `Clock` bean is `Clock.system(zone)`, so `LocalDate.now(clock)` gives the
  local business date of, say, `Europe/Budapest`. `platform.clock=system` and the
  "any other value drops the default bean" switch are gone, and a leftover value now
  refuses to boot instead of being ignored. Declare your own `Clock` bean for a
  different clock.
- `MutableClock` keeps its zone: `reset()` returns to the system clock in the same
  zone, and `fixedAt(instant)` defaults to the current zone rather than UTC.

### Added

- `ProblemDetailLocalizer` (`problemDetailLocalizer` bean): translates a problem's `detail`
  into the request's locale for every problem built from an `ErrorType`, including
  `PlatformException`s, the framework's own errors, the `Idempotency-Key` filter's
  problems and the 401/403 handlers. The default keeps the English text.
- `Problems.of(type: ErrorType, locale, detail, properties, status)`, and the
  `FrameworkError` and `IdempotencyError` enums naming the codes the framework renders.
  `FrameworkExceptionHandler`'s handler methods now take the request `Locale`.
- `Money.roundedTo(scale, rounding)` and `Money.roundedToStep(step, rounding)` round to
  a rule's unit rather than the ISO minor unit (whole forints, thousands of forints).
  Neither has a default rounding mode.
- `Money.div(divisor, scale, rounding)` (with `BigDecimal` and `Int` divisors) and
  `Money.ratioTo(other, scale, rounding)`. A zero divisor throws
  `PlatformException(MoneyError.DIVISION_BY_ZERO)` (`money.division_by_zero`, 500).
- `ExchangeRate(from, to, rate, unit = 1)` and `Money.convert(rate)`, the explicit,
  unrounded currency conversion (`amount * rate / unit`). A rate quoted per 100 units
  goes in as published with `unit = 100`; equality compares the value per unit. A rate
  from another currency throws `CurrencyMismatchException`.
- `Iterable<Money>.sum(currency)`, `Money.isZero`/`isPositive`/`isNegative` and
  `Money.abs()`.
- `PreparedStatement.setMoney` and `ResultSet.getMoney`/`getMoneyOrNull`, for an amount
  stored as a `numeric` column plus a `char(3)` currency column.
- `MoneyJacksonModule` in `platform-web` (`hu.gergoimre.platform.web.json`), registered
  by default and switched off with `platform.web.json.money.enabled=false`.
- `platform.security.csrf.same-origin` runs a new `SameOriginFilter` on the API chain:
  a state-changing request a browser sent from another site (by `Sec-Fetch-Site`, else
  `Origin` against `Host`) is a `403` problem with `code` `request.cross_site_rejected`;
  origins in `platform.security.cors.allowed-origins` pass. Unset, it is on for the
  `cloudflare` and `composite` edges, where Cloudflare Access turns the browser's
  `CF_Authorization` cookie into the authentication header, so a cross-site request
  could arrive authenticated. The code comments that called those edges CSRF-safe
  because "the browser never adds the header" are corrected.
- `platform.security.api.path-patterns` (default `/**`) narrows the API chain to the
  given paths, so an application can serve the rest, such as an SPA that needs its own
  `Content-Security-Policy`, from a `SecurityFilterChain` of its own at the default
  order. If no such chain exists, the application refuses to boot.
  `platform.security.api.public-paths` opens paths inside the API chain without
  authentication, keeping its security headers.
- `ETagSupport.requireIfMatch(request, version, required = true)` rejects a request
  without `If-Match` with `428 Precondition Required` (`ETagRequiredException`,
  `code` `web.etag.if_match_required`, with `expectedETag`). The default stays
  `required = false`, which treats a missing header as unconditional.
- `platform.web.idempotency.purge.enabled` (default `false`) registers
  `IdempotencyKeyPurger`, which deletes expired `idempotency_keys` rows once at startup
  and then every `purge.interval` (default `1h`), after `purge.retention` (default `0s`).
  It uses the application's `Clock`, deletes in batches of 1,000 with
  `FOR UPDATE SKIP LOCKED` (at most 100,000 per run), and logs a failed run without
  ending the schedule.
- `Money.split(parts, scale, remainder)` cuts an amount into shares that sum to it
  exactly: each share is the amount divided by `parts`, truncated toward zero at
  `scale`, and `SplitRemainder.FIRST`, `LAST` or `SPREAD` says where the rest goes.
- Smaller `Money` helpers for accounting code: `signum`; `requireCurrency(expected)`;
  `hasMoreDecimalsThanCurrency()`; `amountExact(scale)` (padded, never rounded);
  `amountInUnitsOf(step)` and its inverse `Money.ofUnits(units, step, currency)` for
  amounts stated in thousands; `div(divisor: Long, scale, rounding)`; precision forms
  `div(divisor, MathContext)` and `ratioTo(other, MathContext)`; and
  `ResultSet.getMoney(amountColumn, currency)`/`getMoneyOrNull(amountColumn, currency)`
  for a column whose currency the schema fixes.

### Fixed

- Spring MVC's request errors that implement `ErrorResponse` without extending
  `ErrorResponseException` no longer fall through to the 500 catch-all. An unknown route
  is `404 request.not_found`, a wrong method `405 request.method_not_allowed` (with
  `Allow`), an unsupported content type `415 request.unsupported_media_type`, an
  unsatisfiable `Accept` `406 request.not_acceptable`, a missing parameter or header
  `400 request.missing_parameter`/`request.missing_header`, and a path variable or
  parameter of the wrong type `400 request.invalid_parameter`. Any other `ErrorResponse`
  keeps its status and headers as `request.rejected`; a 5xx one no longer shows its
  detail.
- A problem written by a filter (the `Idempotency-Key` filter's 400/409/422) now has
  `Content-Type: application/problem+json;charset=UTF-8`. It was sent as ISO-8859-1.
  Every filter-level writer, including the 401/403 handlers, now goes through the new
  `ProblemResponses.write`.
- `docs/operations.md` and the observability guide named `spring-boot-starter-aop` as the
  dependency `@Observed` needs; since Boot 4 it is `spring-boot-starter-aspectj`.
- The testing guide's integration-test pattern now uses Testcontainers 2.x module names
  (`testcontainers-postgresql`, `testcontainers-junit-jupiter`), the
  `org.testcontainers.postgresql.PostgreSQLContainer` package, and `RestTestClient` with
  `@AutoConfigureRestTestClient` in place of `TestRestTemplate`, which Boot 4.2
  deprecates.
- A cross-origin request the API chain's CORS configuration rejects is now a
  `403` problem with `code` `request.cors_rejected`, not Spring's plain-text
  `Invalid CORS request`.
- The schema-migrations guide and troubleshooting now say that an application whose
  own Flyway migrations start at `V1` needs `spring.flyway.baseline-version: 0` next to
  `baseline-on-migrate: true`. With the default baseline version `1`, the library's
  tables make the application's Flyway baseline on a fresh database and silently skip
  its `V1`.
- The published POMs of all four modules now give every dependency an explicit version.
  Dependencies whose version came from the Spring Boot BOM (`nimbus-jose-jwt`,
  `jackson-databind`, the Boot modules, ...) were published without one and resolved
  only for a consumer that applied the same BOM import. The resolved versions are now
  written into the POM and the Gradle module metadata, and the build's
  `verifyPomDependencyVersions` check (part of `check`) fails if one goes missing.

### Documentation

- [`docs/kotlin-backend-foundation.md`](docs/kotlin-backend-foundation.md) is rewritten
  for this baseline: Spring Boot 4.2.1, Kotlin 2.5.0, Java 25, Jackson 3, Spring Modulith
  2.2, jOOQ 3.21, Flyway 12, PostgreSQL 18 and spring-platform 0.10.0. It no longer uses
  durable-tasks. Recurring work is a `ScheduledJob` run by a project-owned `JobRunner`
  (a Postgres advisory lock so one instance runs it at a time, a `job_run` row per run,
  a timeout, metrics and alert rules). Work that must be retried is a database row with
  an attempt count and `next_attempt_at`. Cross-module events use Modulith's JDBC
  registry with staleness limits, a resubmission job and abandonment alerts. The local
  and test profiles switch off OTLP metrics export, so a project without a collector
  does not log a failed push every minute. The other pages, ADR 0001 and AGENTS.md no
  longer refer to durable-tasks.

## [0.9.0] - 2026-10-03

### Changed

- **Breaking**: `CurrencyCode` now holds exactly the currencies Frankfurter v2 serves
  exchange rates for (165 constants) and is the only currency source. It carries
  `symbol`, `symbolPosition` (`SymbolPosition.BEFORE`/`AFTER`) and `displayFractionDigits`
  alongside `numericCode`, `defaultFractionDigits` and `displayName`. `displayName` now
  uses Frankfurter's names.
- **Breaking**: `CurrencyCode.numericCode` is `Int?`, `null` for `CMD`, `CNH`, `GGP`,
  `IMP` and `JEP`.
- `HUF` displays with 0 fraction digits via `displayFractionDigits`; its ISO
  `defaultFractionDigits` stays 2.

### Added

- `ANG`, `CMD`, `CNH`, `GGP`, `IMP`, `JEP`, `XAG`, `XAU`, `XPD` and `XPT`.

### Removed

- **Breaking**: `BOV`, `CHE`, `CHW`, `CLF`, `COU`, `MXV`, `USN`, `UYI`, `VED`, `XAD`,
  `XBA`, `XBB`, `XBC`, `XBD`, `XSU` and `XUA`, which Frankfurter v2 serves no rates for.
- **Breaking**: `CurrencyCode.toJavaCurrency()`. It threw for codes `java.util.Currency`
  does not know; use `code` instead.

## [0.8.2] - 2026-10-03

### Fixed

- Keyed `multipart/*` requests now reach `@RequestPart`/`MultipartFile` controller
  arguments instead of arriving with all parts missing. The idempotency filter no
  longer drains the raw multipart stream; it hashes the parsed parts while retaining
  replay and changed-payload detection. Unparseable or oversized multipart bodies fall
  through to Spring's normal multipart error handling, which `FrameworkExceptionHandler`
  now renders as `413` (`request.payload_too_large`) or `400` (`request.malformed_multipart`)
  instead of a `500`.

## [0.8.1] - 2026-09-04

### Fixed

- The composite security edge no longer requires Cloudflare Access configuration. A
  Google-only deployment can start without an Access team domain, while Access
  assertions remain rejected when no Access validator is configured.

## [0.8.0] - 2026-09-04

### Added

- Added the composite authentication edge, accepting a Cloudflare Access assertion
  when present and a Google-issued identity token otherwise, with both resolving
  through the same principal directory.

### Documentation

- Closed two traps in the multi-tenant RLS/`set_config` recipe
  ([`docs/tenancy.md`](docs/tenancy.md), [`docs/kotlin-backend-foundation.md`](docs/kotlin-backend-foundation.md),
  [`docs/advanced.md`](docs/advanced.md)). `set_config(..., true)` is
  transaction-local, so the recipe now states as a hard rule that every
  tenant-scoped database access — including reads — must run inside an explicit
  transaction, and explicitly warns against "fixing" the resulting failure by
  switching to session scope (`is_local => false`), which instead leaks one
  request's tenant to whichever request next borrows the same pooled connection.
  Every RLS policy example now uses strict `current_setting`, never the
  `missing_ok` form, so a missing tenant throws instead of silently returning zero
  rows. Documentation-only: no tenancy code ships in this library.

## [0.7.0] - 2026-09-03

### Changed

- **Breaking**: the library now targets Spring Boot 4.1.1 (up from 3.5.16) and Jackson 3
  (`tools.jackson.*`, up from Jackson 2). `JdbcIdempotencyStore` and `IdempotencyKeyFilter`'s
  public constructors now take `tools.jackson.databind.json.JsonMapper` instead of
  `com.fasterxml.jackson.databind.ObjectMapper` — a consumer must move its own Jackson
  usage to Jackson 3 alongside this upgrade. No `com.fasterxml.jackson.{databind,core.type,datatype,module}`
  reference remains anywhere in this library; only the unchanged `com.fasterxml.jackson.annotation`
  artifact remains, since Jackson 3's own databind still depends on it. `platformJacksonCustomizer`
  now implements Boot 4's `JsonMapperBuilderCustomizer`. No `jackson-datatype-jsr310`
  dependency: Jackson 3's databind has `java.time` support built in. Kotlin bumped to
  2.3.21 (the version Boot 4.1.1 itself pins). See
  [Errors and problems](docs/guides/errors-and-problems.md),
  [Idempotency](docs/guides/idempotency.md), and [Testing](docs/testing.md).

## [0.6.1] - 2026-08-31

### Fixed

- `CurrencyCode.of()`'s `PlatformException` no longer clobbers the ProblemDetail
  `code` field with the raw invalid currency string. It previously threw with
  `properties = mapOf("code" to code)`, and `FrameworkExceptionHandler` applied
  `PlatformException.properties` onto the response *after* setting the stable
  `code` property, so the exception's own `"code"` entry silently overwrote it —
  clients keying on `code` saw the invalid input instead of
  `money.unknown_currency`. The invalid input is now carried as `invalidCurrency`
  instead. `FrameworkExceptionHandler` also now drops any `PlatformException.properties`
  entry keyed `code`, `traceId`, or `timestamp` — the properties the framework
  itself always sets — so the same class of bug can't recur for any other
  `PlatformException` subclass. See [Errors and problems](docs/guides/errors-and-problems.md)
  and [Troubleshooting](docs/troubleshooting.md).

## [0.6.0] - 2026-08-30

### Added

- `Money.of(amount: BigDecimal, currency: CurrencyCode)` — an alias for the primary
  constructor, so `Money.of(...)` reads as the one entry point whether the amount
  started life as a `BigDecimal` or as text. No behavioural change to arithmetic,
  comparison, or scaling.

### Documentation

- Reframed every `Money` example across `docs/` and `README.md` to lead with the typed
  `Money(BigDecimal, CurrencyCode)` / `Money.of(BigDecimal, CurrencyCode)` construction
  form. The `String`-amount `Money.of` overloads are now documented as boundary
  conveniences only (a request body, a config value, a CSV import) — the same framing
  `CurrencyCode` already had relative to a raw `String` currency.

## [0.5.0] - 2026-08-30

### Breaking changes

- Removed `Money`'s deprecated `Money(amount, java.util.Currency)` constructor. Use
  `Money(amount, CurrencyCode.EUR)` (or any other constant) or `Money.of(amount,
  "EUR")` to resolve a string code.
- Removed the deprecated shared schema resource paths
  `platform/schema/V1__idempotency.sql` and `platform/schema/V1__roles.sql`. Use the
  library-owned migrations at `platform/web/schema/V1__idempotency.sql` and
  `platform/security/schema/V1__roles.sql` (run automatically by each module's
  embedded Flyway instance — see `docs/guides/schema-migrations.md`). A consumer that
  already copied the old files into their own migrations directory keeps working
  unchanged; only the removed `Money` constructor is a behavioural break.

## [0.4.0] - 2026-08-30

### Changed

- **Breaking**: `Money`'s currency is now `hu.gergoimre.platform.core.money.CurrencyCode`,
  a first-class enum covering every active ISO 4217 currency, instead of raw
  `java.util.Currency`. Each constant carries `code`, `numericCode`,
  `defaultFractionDigits`, and `displayName`; `CurrencyCode.of(code)` resolves a string
  and throws `PlatformException(MoneyError.UNKNOWN_CURRENCY)` (`money.unknown_currency`,
  400) for an unrecognised code instead of `IllegalArgumentException`, so a bad code
  from a request body renders as a proper problem response — `ofOrNull` is available
  for callers that want to branch themselves instead. `defaultFractionDigits` is
  `Int?` — `null` (never the JDK's `-1` sentinel) for the seven active fund codes with
  no defined minor unit (`XBA`–`XBD`, `XDR`, `XSU`, `XUA`); `hasMinorUnit` exposes the
  distinction directly. `Money` also gained `scaledToCurrency(rounding)` to scale an
  amount to its currency's minor units — it throws
  `PlatformException(MoneyError.NO_MINOR_UNIT)` (`money.no_minor_unit`, 500) for a
  currency without one, and `scaledToCurrencyOrSelf(rounding)` passes such amounts
  through unchanged instead — and still never rounds implicitly anywhere else. See
  [`docs/guides/money.md`](docs/guides/money.md) for the constant table shape and the
  DTO-mapping recommendation.

  **How to migrate**:
  - `Money.of("10.00", "EUR")` still compiles unchanged (the string overload now
    resolves through `CurrencyCode.of` once, at the edge).
  - `Money(x, Currency.getInstance("EUR"))` becomes `Money(x, CurrencyCode.EUR)`. A
    deprecated `Money(amount, java.util.Currency)` constructor still compiles (with a
    warning) in the meantime; it's removed in 0.5.0.
  - Any `money.currency.currencyCode` becomes `money.currency.code`.

### Added

- Full developer documentation set under `docs/`: a per-module guide for every feature
  (basic to advanced), a configuration/API/schema reference generated from the
  properties classes and source, an operations runbook, a testing guide, an advanced
  guide (extension points, tenancy, the worked-example walkthrough), and
  troubleshooting/FAQ pages with exact error messages. The README is now the front door
  with a 10-minute quick start and a feature map linking every feature to its page. No
  code changes.

## [0.3.0] - 2026-08-29

### Added

- `platform-web` and `platform-security` now own and run their own schema migrations
  through an optional, embedded Flyway instance each, instead of shipping DDL for
  consumers to copy into their own migrations directory. Governed by
  `platform.web.schema.management` and `platform.security.schema.management`
  (`none` | `validate` | `migrate`, default `validate`), each with its own history
  table (`platform_web_schema_history`, `platform_security_schema_history`) so neither
  shares a version line with the application or with each other. Flyway is an optional
  (`compileOnly` + `@ConditionalOnClass`) dependency of both modules, so a consumer
  without `flyway-core` on the classpath is unaffected. Each module's schema migration
  is ordered to complete before the application's own Flyway and before that module's
  beans that read the schema at startup (`IdempotencyStore`, `PermissionRegistry`), and
  a consumer who already copied the old SQL into their own migrations is detected and
  baselined automatically instead of re-running (and failing on) the `CREATE TABLE`.
  The idempotency schema moved to `platform/web/schema/V1__idempotency.sql` and the
  roles schema to `platform/security/schema/V1__roles.sql`; the old shared
  `platform/schema/V1__idempotency.sql` / `platform/schema/V1__roles.sql` paths are
  kept, unchanged, for one more release and are deprecated. See docs/guides/schema-migrations.md.
  `examples/single-tenant` and `examples/multi-tenant` no longer
  carry copied migration files, relying on the properties instead.

## [0.2.1] - 2026-08-29

### Fixed

- `platform-web`: `PlatformWebAutoConfiguration` now carries
  `@AutoConfigureAfter(DataSourceAutoConfiguration::class, JdbcTemplateAutoConfiguration::class)`,
  fixing a bug where its `jdbcIdempotencyStore` bean's `@ConditionalOnBean(JdbcTemplate::class)`
  was evaluated before Boot registered its own `JdbcTemplate`, so the condition was
  always false and the entire `Idempotency-Key` filter silently never registered on a
  real consumer's classpath — `@RequiresIdempotencyKey` endpoints accepted requests with
  no key and replays executed twice.
- `platform-observability`: the `Clock` bean moved out of `ObservabilityAutoConfiguration`
  into its own `PlatformClockAutoConfiguration`, registered in
  `AutoConfiguration.imports` with `@AutoConfigureOrder(Ordered.HIGHEST_PRECEDENCE)`, so
  it is guaranteed to run before any other auto-configuration (in this library or a
  consumer's) that itself declares `@ConditionalOnMissingBean(Clock::class)`.
- `platform-core`/`platform-web`: `InvalidCursorException` is now a `PlatformException`
  (`ErrorType` `paging.invalid_cursor`, `400`) instead of a plain `RuntimeException`, so
  a tampered or malformed cursor renders as `400` through `FrameworkExceptionHandler`'s
  generic tier instead of falling through to the catch-all `500`.
- Publishing: every module now publishes a `-sources.jar` (`withSourcesJar()` in
  `platform.publishing-conventions`) alongside its main and POM artifacts.

## [0.2.0] - 2026-08-28

### Added

- `platform-core`: `ErrorType` now derives a default `message` from its `code`'s last
  dot-segment (e.g. `account.not_found` -> `"Not found"`), so a throw site no longer has
  to repeat a sentence the error type already implies. `PlatformException`'s `message`
  parameter is now optional (defaulting to `errorType.message`) — existing positional
  calls that pass an explicit message still compile unchanged.
- `platform-security`: the management chain's allow-list is now configurable via
  `platform.security.management.permitted-endpoints` (default `health`, `info`,
  `prometheus` — unchanged behaviour when unset), so a project can expose an
  additional Actuator endpoint (e.g. `metrics`) on the management port without
  replacing the whole security chain. See README's "Management port" section.

## [0.1.0] - 2026-08-28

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
- `platform-security`: the security edge (`ClaimsPrincipalConverter`, with
  Cloudflare Access / generic OIDC / local-dev implementations selected by
  `platform.security.edge`, guarded at startup by `EdgeConfigurationGuard`), one API
  `SecurityFilterChain` plus a management-port chain (`SecurityConfiguration`),
  `@HasAuthority` (a templated `@PreAuthorize` meta-annotation) and
  `PermissionRegistry` (fails startup on an undeclared or unknown authority, checked
  against both `role_permissions` and every `@HasAuthority`-annotated endpoint), a
  `roles`/`role_permissions`/`user_roles` schema shipped as
  `platform/schema/V1__roles.sql` (deliberately no tenant column), RFC 9457
  `ProblemDetail`-rendering `AuthenticationEntryPoint`/`AccessDeniedHandler`, and a
  `LocalTokenMinter` plus committed dev JWK for local-edge token minting.
  `PlatformSecurityArchRules` (JWT-shaped types never leak past the edge package,
  `@PreAuthorize` never used directly outside `@HasAuthority`) ships in this module's
  `testFixtures`.
- `examples/single-tenant` and `examples/multi-tenant`: runnable Spring Boot apps
  proving both shapes boot on all four modules together, each with an integration
  test against a Testcontainers-managed Postgres. `examples/multi-tenant` is the
  worked example for `docs/tenancy.md` — a `TenantId` type and an
  `AppPrincipal.tenantId` extension property, defined entirely in the example, never
  in a library module.
- `docs/tenancy.md`: the tenant-agnostic design rule explained in full, with the
  worked multi-tenant example and the row-level-security pattern a Postgres-backed
  project generalizes it into.
- `docs/adr/0001-design.md`: the design rationale for the four-module split, the
  tenant-agnostic rule, the single-chain-per-deployment security edge, RFC 9457
  errors, the idempotency filter, and clock discipline.
- Two cross-module fixes surfaced by `platform-security`'s integration tests and
  applied retroactively to `platform-web`: `Problems`'s `ObjectProvider<Tracer>`
  dependency needed `micrometer-tracing` as an `api` dependency, not `compileOnly`,
  because Spring's bean-type-deduction reflection needs `Tracer` loadable on every
  consumer's classpath, not just where it's declared; and the `idempotencyKeyFilter`
  and `requestContextMdcFilter` beans' `@ConditionalOnMissingBean` conditions moved
  from the shared `Filter` type to each bean's own name, since scoping by type meant
  the alphabetically-second filter silently never registered when both modules were
  used together (the normal case).
