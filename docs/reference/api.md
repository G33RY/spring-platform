# API reference

The public types in each module, grouped by package, with their contracts: what a
`null` return means, thread-safety, and when an exception is thrown. This page favors
precision over prose — for the "why" and worked examples, see the linked guide.

## `platform-core`

No Spring dependency. Every type here is safe to use from a batch job, a CLI, or any
non-Spring service.

### `hu.gergoimre.platform.core.error`

**`ErrorType`** — interface.
```kotlin
interface ErrorType {
    val code: String
    val status: Int
    val message: String // default: code's last dot-segment, underscores→spaces, first char capitalized
}
```
`status` is a plain `Int`, not `HttpStatus` — platform-core has no Spring dependency;
`platform-web`'s renderer converts with `HttpStatus.valueOf(errorType.status)`.
Implementations are expected to be `enum class`es — immutable, thread-safe by
construction. `message` has a working default; override it to supply your own sentence.

**`PlatformException`** — `open class`, extends `RuntimeException`.
```kotlin
open class PlatformException(
    val errorType: ErrorType,
    override val message: String = errorType.message,
    val properties: Map<String, Any?> = emptyMap(),
    cause: Throwable? = null,
) : RuntimeException(message, cause)
```
`properties` goes to the wire **verbatim** via `platform-web`'s `Problems` (except the
framework-owned keys in `Problems.RESERVED_PROPERTY_KEYS`, which are dropped) — never put
internal state or another user's data in it. Subclass only when a payload shape
recurs across multiple throw sites (see `InvalidCursorException`, `ETagMismatchException`);
an error with no extra data just throws `PlatformException(SomeError.CODE)` directly. No
`equals`/`hashCode` override. See [Errors and Problems](../guides/errors-and-problems.md).

### `hu.gergoimre.platform.core.security`

**`Permission`** — interface, one property: `val authority: String`. No instances live
in `platform-core` — each module/app declares its own catalogue as a typed enum
implementing this.

**`PrincipalKind`** — enum, exactly `HUMAN` and `SERVICE`.

**`AppPrincipal`** — `data class`.
```kotlin
data class AppPrincipal(
    val subject: String,
    val kind: PrincipalKind,
    val authorities: Set<String> = emptySet(),
    val attributes: Map<String, String> = emptyMap(),
) {
    fun has(permission: Permission): Boolean
    fun attribute(key: String): String?           // null if absent
    fun requireAttribute(key: String): String      // throws NoSuchElementException("Missing required AppPrincipal attribute \"$key\"") if absent
    override fun toString(): String                // subject → ***, attributes → keys only
}
```
Immutable if constructed with genuinely immutable `authorities`/`attributes` collections
(Kotlin's `Set`/`Map` typing is read-only, not deep-immutable). `equals`/`hashCode` are
**not** masked — only `toString()` is; never log an `AppPrincipal` via anything other
than its own `toString()`. See [Authentication](../guides/authentication.md).

### `hu.gergoimre.platform.core.money`

**`SymbolPosition`** — `enum class { BEFORE, AFTER }`, where `CurrencyCode.symbol` sits relative to the amount.

**`CurrencyCode`** — `enum class`, one constant per currency Frankfurter v2 serves rates for
(165 constants; the enum is the only currency source — see the guide).
```kotlin
enum class CurrencyCode(
    val numericCode: Int?,                    // null for CMD, CNH, GGP, IMP, JEP
    val defaultFractionDigits: Int?,          // ISO minor units; null for XDR, XAG, XAU, XPD, XPT and the non-ISO codes
    val displayName: String,
    val symbol: String,
    val symbolPosition: SymbolPosition,
    val displayFractionDigits: Int = defaultFractionDigits ?: 2, // HUF overrides to 0
) {
    // USD, EUR, HUF, ... every other currency
    ;
    val code: String                          // == name, e.g. "USD"
    val hasMinorUnit: Boolean                 // defaultFractionDigits != null
    companion object {
        fun of(code: String): CurrencyCode     // throws PlatformException(MoneyError.UNKNOWN_CURRENCY)
        fun ofOrNull(code: String): CurrencyCode?
    }
}

enum class MoneyError(override val code: String, override val status: Int) : ErrorType {
    UNKNOWN_CURRENCY, // "money.unknown_currency", 400
    NO_MINOR_UNIT,    // "money.no_minor_unit", 500
    DIVISION_BY_ZERO, // "money.division_by_zero", 500
}
```
`of` never throws `IllegalArgumentException` for an unrecognised code — always
`PlatformException` — so a bad code from a request body renders as a normal problem
response.

**`Money`** — plain class (not a data class), `Comparable<Money>`.
```kotlin
class Money(val amount: BigDecimal, val currency: CurrencyCode) : Comparable<Money> {
    operator fun plus(other: Money): Money   // throws CurrencyMismatchException cross-currency
    operator fun minus(other: Money): Money  // throws CurrencyMismatchException cross-currency
    operator fun unaryMinus(): Money
    operator fun times(factor: BigDecimal): Money
    operator fun times(factor: Int): Money
    val isZero: Boolean
    val isPositive: Boolean
    val isNegative: Boolean
    val signum: Int                                       // -1, 0 or 1
    fun abs(): Money
    fun requireCurrency(expected: CurrencyCode): Money    // this, or CurrencyMismatchException
    fun hasMoreDecimalsThanCurrency(): Boolean            // significant digits > ISO minor unit; NO_MINOR_UNIT if none
    fun amountExact(scale: Int): BigDecimal               // padded to scale, never rounded; IllegalArgumentException if finer
    fun amountInUnitsOf(step: BigDecimal): BigDecimal     // whole number of steps; IllegalArgumentException if not a multiple
    fun div(divisor: BigDecimal, scale: Int, rounding: RoundingMode): Money // throws PlatformException(MoneyError.DIVISION_BY_ZERO) for 0
    fun div(divisor: Int, scale: Int, rounding: RoundingMode): Money
    fun div(divisor: Long, scale: Int, rounding: RoundingMode): Money
    fun div(divisor: BigDecimal, mathContext: MathContext): Money          // significant digits; DIVISION_BY_ZERO for 0
    fun ratioTo(other: Money, scale: Int, rounding: RoundingMode): BigDecimal // same currency; DIVISION_BY_ZERO if other is 0
    fun ratioTo(other: Money, mathContext: MathContext): BigDecimal
    fun split(parts: Int, scale: Int, remainder: SplitRemainder): List<Money> // shares sum exactly; parts >= 1
    fun roundedTo(scale: Int, rounding: RoundingMode): Money                 // scale >= 0; 0 = whole units
    fun roundedToStep(step: BigDecimal, rounding: RoundingMode): Money       // step > 0; multiple of step, in the same units
    fun convert(rate: ExchangeRate): Money  // amount * rate.rate / rate.unit in rate.to, unrounded; CurrencyMismatchException if rate.from != currency
    fun scaledToCurrency(rounding: RoundingMode = RoundingMode.HALF_EVEN): Money       // ISO minor unit; throws PlatformException(MoneyError.NO_MINOR_UNIT) if !currency.hasMinorUnit
    fun scaledToCurrencyOrSelf(rounding: RoundingMode = RoundingMode.HALF_EVEN): Money // returns this unchanged if !currency.hasMinorUnit
    override fun compareTo(other: Money): Int // throws CurrencyMismatchException cross-currency
    override fun equals(other: Any?): Boolean // numeric value (BigDecimal.compareTo) + currency, not BigDecimal.equals
    companion object {
        fun of(amount: BigDecimal, currency: CurrencyCode): Money    // alias for the primary constructor
        fun of(amount: String, currency: CurrencyCode): Money        // boundary use: amount as text
        fun of(amount: String, currencyCode: String): Money          // boundary use: amount and currency as text, resolves via CurrencyCode.of
        fun ofUnits(units: BigDecimal, step: BigDecimal, currency: CurrencyCode): Money // units * step; inverse of amountInUnitsOf
        fun zero(currency: CurrencyCode): Money
    }
}

fun Iterable<Money>.sum(currency: CurrencyCode): Money  // empty -> zero(currency); CurrencyMismatchException on any other currency

enum class SplitRemainder { FIRST, LAST, SPREAD } // where Money.split puts the rest

class CurrencyMismatchException(
    val left: CurrencyCode,
    val right: CurrencyCode,
    message: String = "Cannot combine ${left.code} and ${right.code}",
) : IllegalArgumentException
```
No `/` operator and no rounding on any arithmetic operator — raw `BigDecimal`
arithmetic. Rounding happens only in `scaledToCurrency`, `roundedTo`, `roundedToStep`,
`div`, `ratioTo` and `split`; all but `scaledToCurrency` require an explicit
`RoundingMode` (`split` truncates and places the rest as told).
`min`/`max`/`minOf`/`maxOf` work through `compareTo`. Immutable, thread-safe. See
[Money](../guides/money.md).

**`ExchangeRate`** — plain class; `unit` `from` = `rate` `to`.
```kotlin
class ExchangeRate(val from: CurrencyCode, val to: CurrencyCode, val rate: BigDecimal, val unit: Int = 1) {
    val perUnit: BigDecimal // rate / unit: exact for a power-of-ten unit, else MathContext.DECIMAL128
}
// rate > 0; unit >= 1; from == to only with rate == unit (IllegalArgumentException otherwise)
// equals compares the value per unit exactly; toString() is "1 EUR = 391.25 HUF", "100 JPY = 251.48 HUF"
```
No date or source: provenance is the consumer's to record.

**JDBC helpers** — top-level extension functions, no Spring dependency:
```kotlin
fun PreparedStatement.setMoney(amountIndex: Int, currencyIndex: Int, money: Money)
fun ResultSet.getMoney(amountColumn: String, currencyColumn: String): Money        // IllegalStateException on NULL or unknown stored code
fun ResultSet.getMoneyOrNull(amountColumn: String, currencyColumn: String): Money? // null when both columns are NULL
fun ResultSet.getMoney(amountColumn: String, currency: CurrencyCode): Money        // fixed currency; IllegalStateException on NULL
fun ResultSet.getMoneyOrNull(amountColumn: String, currency: CurrencyCode): Money? // fixed currency; null on NULL
```

### `hu.gergoimre.platform.core.paging`

**`Cursor`** — `@JvmInline value class(val token: String)`. Opaque; the only legal
operations are `CursorCodec.encode`/`decode`.

**`CursorError`** / **`InvalidCursorException`**:
```kotlin
enum class CursorError(override val code: String, override val status: Int) : ErrorType {
    INVALID_CURSOR("paging.invalid_cursor", 400),
}
class InvalidCursorException(message: String) : PlatformException(CursorError.INVALID_CURSOR, message)
```

**`CursorCodec`**:
```kotlin
class CursorCodec(
    private val currentKey: ByteArray,
    private val previousKeys: List<ByteArray> = emptyList(),
) {
    fun encode(values: Map<String, String>): Cursor              // always signs with currentKey
    fun decode(cursor: Cursor): Map<String, String>               // throws InvalidCursorException on any failure
}
```
Verification checks `currentKey` first, then every `previousKeys` entry in order —
enables key rotation with no invalidation window. Every failure path (malformed token,
malformed base64, signature matches no known key) throws `InvalidCursorException`, never
a raw exception type. `CursorCodec` does not defensively copy its key `ByteArray`s —
don't mutate a key array after construction. See [Pagination](../guides/pagination.md).

### `hu.gergoimre.platform.core.event`

**`DomainEvent`** — interface, no default implementations:
```kotlin
interface DomainEvent {
    val eventId: UUID       // stable identity, for dedup on the consuming side
    val occurredAt: Instant // from an injected Clock — never Instant.now()
    val version: Int        // schema version, incremented on a breaking payload change
}
```
Implementations add their own payload fields. The clock-discipline gates apply to
whatever constructs a concrete implementation, not to this interface. See
[Domain events and ids](../guides/domain-events-and-ids.md).

### `hu.gergoimre.platform.core.id`

**`deterministicId`** — top-level function:
```kotlin
fun deterministicId(namespace: String, id: String): UUID
```
`UUID.nameUUIDFromBytes("$namespace:$id".toByteArray(UTF_8))` — pure, deterministic, no
randomness. The `:` delimiter is part of the hashed input, so `("ab","c")` and
`("a","bc")` never collide despite sharing raw characters.

**`Identifier`** — marker interface plus two JDBC extension functions, no Spring
dependency:
```kotlin
interface Identifier { val value: UUID }
fun PreparedStatement.setIdentifier(parameterIndex: Int, id: Identifier)
fun <T : Identifier> ResultSet.getIdentifier(columnLabel: String, factory: (UUID) -> T): T
```
Intended pattern: `@JvmInline value class AccountId(val value: UUID) : Identifier`.
Implementing `Identifier` is optional — it exists only to make the two helpers work
generically; do not introduce a shared open/abstract identifier base class instead
(a value class can't extend one, and it would make ids interchangeable again). Jackson
needs no extra code as long as the wrapped `value` is non-null (`UUID`, never `UUID?`).

## `platform-web`

### `hu.gergoimre.platform.web.error`

**`Problems`** — the one `ProblemDetail` builder:
```kotlin
class Problems(
    private val clock: Clock,
    private val tracerProvider: ObjectProvider<Tracer>,
    private val localizer: ProblemDetailLocalizer = ProblemDetailLocalizer.DEFAULT,
) {
    fun of(
        type: ErrorType,
        locale: Locale,
        detail: String = type.message,
        properties: Map<String, Any?> = emptyMap(),
        status: HttpStatusCode = HttpStatusCode.valueOf(type.status),
    ): ProblemDetail
    fun of(status: HttpStatus, detail: String, code: String, extra: ProblemDetail.() -> Unit = {}): ProblemDetail

    companion object {
        val RESERVED_PROPERTY_KEYS: Set<String> // "code", "traceId", "timestamp"
    }
}
```
Always sets `code`, `traceId` (`null` if no `Tracer` bean or no current span — never
throws), `timestamp` (`Instant.now(clock)`). The `ErrorType` overload takes `detail`
from the localizer when it returns one, and copies `properties` onto the body, dropping
any entry that reuses one of the `RESERVED_PROPERTY_KEYS` instead of letting it
overwrite the framework-set value. The `status`/`code` overload is not localized;
`extra` runs last, letting you add fields.

**`ProblemDetailLocalizer`** — `fun interface`, the `problemDetailLocalizer` bean:
```kotlin
fun interface ProblemDetailLocalizer {
    fun localize(type: ErrorType, properties: Map<String, Any?>, locale: Locale): String? // null keeps the English detail
    companion object { val DEFAULT: ProblemDetailLocalizer } // always null
}
```

**`FrameworkError`** — `enum class : ErrorType`, the codes the framework renders:
`INVALID` (`request.invalid`, 400), `MALFORMED` (`request.malformed`, 400),
`MALFORMED_MULTIPART` (`request.malformed_multipart`, 400), `PAYLOAD_TOO_LARGE`
(`request.payload_too_large`, 413), `NOT_FOUND` (`request.not_found`, 404),
`METHOD_NOT_ALLOWED` (`request.method_not_allowed`, 405), `NOT_ACCEPTABLE`
(`request.not_acceptable`, 406), `UNSUPPORTED_MEDIA_TYPE`
(`request.unsupported_media_type`, 415), `MISSING_PARAMETER` (`request.missing_parameter`,
400), `MISSING_HEADER` (`request.missing_header`, 400), `INVALID_PARAMETER`
(`request.invalid_parameter`, 400), `REJECTED` (`request.rejected`, the exception's
status), `UNAUTHORIZED` (`auth.unauthorized`, 401), `FORBIDDEN` (`auth.forbidden`, 403),
`INTERNAL` (`internal`, 500). `message` is the English `detail`.

**`ProblemResponses`** — writes a `ProblemDetail` to an `HttpServletResponse` outside
Spring MVC (filters, Spring Security handlers):
```kotlin
object ProblemResponses {
    const val PROBLEM_JSON = "application/problem+json"
    fun write(response: HttpServletResponse, problem: ProblemDetail, objectMapper: JsonMapper)
}
```
Sets the status from `problem.status`, `Content-Type: application/problem+json;charset=UTF-8`,
and writes the body with `objectMapper`. Every problem the library writes from a filter
goes through it.

**`FrameworkExceptionHandler`** — `@RestControllerAdvice`. See
[Errors and Problems](../guides/errors-and-problems.md) for the full status table; every
handler here returns a `ProblemDetail`, never throws further.

### `hu.gergoimre.platform.web.json`

**`MoneyJacksonModule`** — Jackson 3 `SimpleModule` for `Money`, registered by
`PlatformWebAutoConfiguration` as the `platformMoneyJacksonModule` bean (override by
name). Writes `{"amount":"<plain BigDecimal text>","currency":"<code>"}`; reads only that
shape and reports anything else (numeric amount, missing field, unknown code) as a
`MismatchedInputException`, which `FrameworkExceptionHandler` renders as
`400 request.malformed`. See [Send and store Money](../guides/money-wire-and-storage.md#putting-money-on-the-wire).

### `hu.gergoimre.platform.web.etag`

```kotlin
object ETagSupport {
    fun toETag(version: Any): String                                   // "\"$version\""
    fun requireIfMatch(request: HttpServletRequest, currentVersion: Any, required: Boolean = false)
}
enum class ETagError : ErrorType {
    VERSION_MISMATCH,      // "web.etag.version_mismatch", 409
    PRECONDITION_REQUIRED, // "web.etag.if_match_required", 428
}
class ETagMismatchException(expectedETag: String, providedIfMatch: String?) : PlatformException(ETagError.VERSION_MISMATCH, ...)
class ETagRequiredException(expectedETag: String) : PlatformException(ETagError.PRECONDITION_REQUIRED, ...)
```
A stale `If-Match` throws `ETagMismatchException`. A missing one throws
`ETagRequiredException` when `required = true`, and is otherwise treated as
unconditional. `If-Match: *` always passes.

### `hu.gergoimre.platform.web.idempotency`

```kotlin
annotation class RequiresIdempotencyKey  // @Target(FUNCTION, CLASS)

interface IdempotencyStore {
    fun begin(scope: IdempotencyScope, requestHash: String, now: Instant, ttl: Duration): IdempotencyBeginResult
    fun complete(scope: IdempotencyScope, response: StoredResponse, now: Instant)
    fun release(scope: IdempotencyScope)
}
data class IdempotencyScope(val key: String, val principalSubject: String, val endpoint: String)
class StoredResponse(val statusCode: Int, val contentType: String?, val body: ByteArray, val headers: Map<String, List<String>> = emptyMap()) // plain class with hand-written equals/hashCode over the ByteArray body
sealed interface IdempotencyBeginResult {
    data object Began : IdempotencyBeginResult
    data object InProgress : IdempotencyBeginResult
    data class Completed(val requestHash: String, val response: StoredResponse) : IdempotencyBeginResult
}
enum class IdempotencyError : ErrorType { KEY_REQUIRED, KEY_TOO_LONG, PAYLOAD_TOO_LARGE, IN_PROGRESS, PAYLOAD_MISMATCH } // the filter's 400/400/413/409/422 problems
class IdempotencyKeyPurger(jdbcTemplate: JdbcTemplate, clock: Clock, retention: Duration, interval: Duration) : SmartLifecycle {
    fun purgeExpired(): Int // one run now: deletes rows expired for `retention`, returns the count
}
```
`begin` **must** be atomic against concurrent callers for the same scope (a DB unique
constraint, a `SETNX`, ...) — a custom `IdempotencyStore` implementation owns that
guarantee; the interface only specifies the outcome. `JdbcIdempotencyStore` is the
shipped implementation. `IdempotencyKeyPurger` is registered only with
`platform.web.idempotency.purge.enabled=true`. See [Idempotency](../guides/idempotency.md) for the complete
request-flow, status-code, and TTL contract.

### `hu.gergoimre.platform.web.security`

**`AppPrincipalArgumentResolver`** — `HandlerMethodArgumentResolver`, type-based (matches
any controller parameter typed `AppPrincipal`, no annotation needed). Throws
`IllegalStateException` if no `AppPrincipal` is on the `SecurityContext` — never returns
`null`. An endpoint reaching a controller is expected to already be behind
platform-security's default-deny chain; a missing principal here is a wiring bug.

### `hu.gergoimre.platform.web.schema`

```kotlin
enum class SchemaManagement { NONE, VALIDATE, MIGRATE }
class PlatformWebSchemaInitializer(dataSource: DataSource, management: SchemaManagement) // side effect runs in init{}
```
See [Schema migrations](../guides/schema-migrations.md).

## `platform-security`

### `hu.gergoimre.platform.security.authz`

```kotlin
@Target(FUNCTION, CLASS) @Retention(RUNTIME) @PreAuthorize("hasAuthority('{value}')")
annotation class HasAuthority(val value: String)

class PermissionSet(val permissions: Collection<Permission>)

class PermissionRegistry(
    sets: List<PermissionSet>,
    private val roleAuthorityReader: RoleAuthorityReader,
    private val handlerMapping: RequestMappingHandlerMapping,
) : ApplicationRunner {
    val known: Map<String, Permission>
}
```
`PermissionRegistry` runs before the app is marked ready; it throws `IllegalStateException`
(never serves a request) on either an undeclared authority in `role_permissions` or an
undeclared `@HasAuthority` value on a mapped endpoint. It does **not** warn about a
declared permission no role currently grants. See
[Authorization](../guides/authorization.md).

### `hu.gergoimre.platform.security.chain`

```kotlin
class SameOriginFilter(trustedOrigins: List<String>, problems: Problems, objectMapper: JsonMapper) :
    OncePerRequestFilter
```
The API chain's cross-site check, added after the CORS filter when
`PlatformSecurityProperties.sameOriginCheckEnabled()` is true
(`platform.security.csrf.same-origin`, on by default for `cloudflare` and `composite`).
`trustedOrigins` is `platform.security.cors.allowed-origins` as the API chain's
`CorsConfiguration` parsed it (one origin per element): when it holds a usable origin, it
is also the only reference for a request without `Sec-Fetch-Site`, never the `Host` header.
See [Configure the filter chains](../guides/security-chains.md#cross-site-requests).

### `hu.gergoimre.platform.security.edge`

```kotlin
interface PrincipalDirectory {
    fun findHumanByEmail(email: String): AppPrincipal?   // null = authenticated at the edge, not provisioned here
    fun findServiceClient(clientId: String): AppPrincipal?
}

open class ClaimsPrincipalConverter(private val directory: PrincipalDirectory) : Converter<Jwt, AbstractAuthenticationToken> {
    final override fun convert(source: Jwt): AbstractAuthenticationToken // throws NotProvisionedException if extractPrincipal returns null
    protected open fun extractPrincipal(jwt: Jwt, directory: PrincipalDirectory): AppPrincipal? // base: jwt.subject → findHumanByEmail
}

class LocalTokenMinter(private val signingKey: RSAKey, private val clock: Clock, private val issuer: String, private val audience: String) {
    fun mintForHuman(email: String, ttl: Duration = Duration.ofHours(1)): String
    fun mintForService(clientId: String, ttl: Duration = Duration.ofHours(1)): String
}

// edge=composite: Cloudflare Access when Cf-Access-Jwt-Assertion is present, else a
// Google identity token on Authorization: Bearer. Both resolve through
// CloudflareAccessPrincipalConverter, keyed on `email`.
class CompositeEdgeConfiguration(private val properties: PlatformSecurityProperties)
```
**`PrincipalDirectory` is never implemented by this library** — you provide it, backed by
your own user/service-account store. A `null` return means "authenticated at the edge,
not provisioned in this application" and renders as `401`. No caching is done by the
library — it's called once per authenticated request (the chain is stateless); cache
inside your own implementation if the lookup is expensive. `ClaimsPrincipalConverter.convert`
is `final`; only `extractPrincipal` is overridable per edge. See
[Authentication](../guides/authentication.md).

### `hu.gergoimre.platform.security.error`

```kotlin
enum class SecurityError : ErrorType {
    CORS_REJECTED,       // "request.cors_rejected", 403
    CROSS_SITE_REJECTED, // "request.cross_site_rejected", 403
}
class ProblemDetailCorsProcessor(problems: Problems, objectMapper: JsonMapper) : DefaultCorsProcessor
```
`ProblemDetailCorsProcessor` is the API chain's CORS processor: Spring's checks, with a
rejection written as a `SecurityError.CORS_REJECTED` problem through `ProblemResponses`.
`ProblemDetailAuthEntryPoint` and `ProblemDetailAccessDeniedHandler` write the
`auth.unauthorized`/`auth.forbidden` problems the same way.

### `hu.gergoimre.platform.security.schema`

Same shape as `platform-web`'s — `SchemaManagement` enum,
`PlatformSecuritySchemaInitializer`. See [Schema migrations](../guides/schema-migrations.md).

### `hu.gergoimre.platform.security.test` (testFixtures)

```kotlin
object PlatformSecurityArchRules {
    val jwtStaysAtTheEdge: ArchRule    // no class outside a `..edge..` package may depend on org.springframework.security.oauth2..
    val noRawPreAuthorize: ArchRule    // no class outside a `..authz..` package may depend on @PreAuthorize/@PostAuthorize
}
```
Run against your own compiled classes with `ClassFileImporter().importPackages("your.app.package")`.
See [Authorization](../guides/authorization.md#platformsecurityarchrules).

## `platform-observability`

### `hu.gergoimre.platform.observability.logging`

```kotlin
fun interface RequestContextContributor {
    fun contribute(request: HttpServletRequest): Map<String, String> // empty map contributes nothing
}
class PrincipalRequestContextContributor : RequestContextContributor // adds "principal.subject" only, when authenticated
```
Register additional `RequestContextContributor` beans (any name) to add MDC keys — every
bean of this type in the context is applied; this is the seam a multi-tenant project
uses to add a `tenant` key. See [Observability](../guides/observability.md) and
[`docs/tenancy.md`](../tenancy.md).

### `hu.gergoimre.platform.observability.test` (testFixtures)

```kotlin
class MutableClock(private var delegate: Clock = Clock.systemUTC()) : Clock() {
    fun fixedAt(instant: Instant, zone: ZoneId = this.zone)
    fun advance(by: Duration)
    fun reset() // the running system clock, in the same zone
}
```
One instance per test/context — if several components share a Spring context, they
share this clock; reset between tests rather than relying on a fresh instance. See
[Testing](../testing.md).

## Module dependency matrix

| Module | platform-core | platform-web | platform-security | platform-observability | Applies Spring Boot plugin | Publishes |
| --- | :---: | :---: | :---: | :---: | :---: | :---: |
| platform-core | — | — | — | — | no | yes |
| platform-web | api (main) | — | — | test source set (consumes observability's testFixtures) | no | yes |
| platform-security | api (main) | implementation (main) | — | test source set (consumes observability's testFixtures) | no | yes |
| platform-observability | api (main) | — | — | — | no | yes |
| examples/single-tenant | implementation | implementation | implementation | implementation | **yes** | no (`Not published`) |
| examples/multi-tenant | implementation | implementation | implementation | implementation | **yes** | no (`Not published`) |

Notes:

- Only the two examples apply the actual Spring Boot Gradle plugin (`bootRun`/`bootJar`)
  — the four library modules use only `platform.spring-conventions` (a Spring Boot BOM
  import for dependency versions), never the plugin itself.
- `platform-security` depends on `platform-web` internally (for `Problems`, to render
  its own 401/403) but does **not** re-export it as `api` — a consumer that wants
  platform-web's public API directly (e.g. `Problems`, `ETagSupport`) must add
  `platform-web` explicitly, which both examples do.
- `platform-observability` is a `test`+`testFixtures`-only dependency of both
  `platform-web` and `platform-security` (for `MutableClock` in their own test suites) —
  it is not on their **main** compile classpath; a real application still adds it
  explicitly for the `Clock` bean and MDC filter.

The rest of this page is the full type-level contract of every public type these
modules expose.

## Auto-configuration classes

Each entry point is a `@AutoConfiguration`, discoverable via
`org.springframework.boot.autoconfigure.AutoConfiguration.imports`; exclude one with
`@SpringBootApplication(exclude = [SomeAutoConfiguration::class])` if you need to
replace what it wires with your own beans.

| Class | Module | Wires |
| --- | --- | --- |
| `PlatformWebAutoConfiguration` | platform-web | `Problems`, `ProblemDetailLocalizer`, `FrameworkExceptionHandler`, Jackson defaults, `MoneyJacksonModule`, the `AppPrincipal` argument resolver, the Idempotency-Key filter. |
| `PlatformWebSchemaAutoConfiguration` | platform-web | The optional embedded Flyway instance for `idempotency_keys` — see [Schema migrations](../guides/schema-migrations.md). |
| `PlatformSecurityAutoConfiguration` | platform-security | `@HasAuthority` method security in every application; in a servlet web application only, the edge, the API and management filter chains, and `PermissionRegistry`. A reactive (WebFlux) application refuses to start. |
| `PlatformSecuritySchemaAutoConfiguration` | platform-security | The optional embedded Flyway instance for `roles`/`role_permissions`/`user_roles` — see [Schema migrations](../guides/schema-migrations.md). |
| `ObservabilityAutoConfiguration` | platform-observability | Common metric tags, HTTP SLO buckets, `ObservedAspect`, the request-context MDC filter. |
| `PlatformClockAutoConfiguration` | platform-observability | The `Clock` bean, `Clock.system(platform.clock.zone)` (`PlatformClockProperties`) — see [Clock discipline](../guides/clock.md). |

## Full-text KDoc

Every type above carries its own KDoc in source with the exact rationale behind each
design choice — this reference summarizes contracts; read the source (linked from each
guide page) for the "why" behind a specific line.

## Next steps

- [KDoc (generated)](https://g33ry.github.io/spring-platform/api/): the full API
  documentation from the source.
- [Configuration reference](configuration.md): the properties that feed these types.
- [Error responses](error-responses.md): every status and `code` the framework produces.
