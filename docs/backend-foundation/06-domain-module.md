# 06. Domain module

**Step 6 of 14.** This page sets up one domain module: its declaration, permissions, errors, API, events, controller, service and repository.

Generate this shape for every entry in `{{modules}}`. The example module is `account` with entity `Account(id, email, displayName, status)`; substitute the real entities and operations.

**`account/ModuleMetadata.kt`** — the module's declaration

```kotlin
package {{pkg}}.account

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

@PackageInfo
@ApplicationModule(displayName = "Account", allowedDependencies = ["platform"])
class ModuleMetadata
```

Kotlin cannot write `package-info.java`, and a `package-info.kt` holding only `@file:` annotations compiles to no class at all, so Modulith would never see the declaration. `@PackageInfo` makes a type stand in for the package instead: one `ModuleMetadata` per module package, and one per named interface below.

**`account/api/ModuleMetadata.kt`**

```kotlin
package {{pkg}}.account.api

import org.springframework.modulith.NamedInterface
import org.springframework.modulith.PackageInfo

@PackageInfo
@NamedInterface("api")
class ModuleMetadata
```

**`account/events/ModuleMetadata.kt`**

```kotlin
package {{pkg}}.account.events

import org.springframework.modulith.NamedInterface
import org.springframework.modulith.PackageInfo

@PackageInfo
@NamedInterface("events")
class ModuleMetadata
```

Sub-packages of a module are internal unless declared as a named interface. A module that consumes another module's `api` lists it: `allowedDependencies = ["platform", "account :: api"]`. Never list `internal`.

**`account/AccountPermission.kt`**

```kotlin
package {{pkg}}.account

import hu.gergoimre.platform.core.security.Permission
import hu.gergoimre.platform.security.authz.PermissionSet
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

enum class AccountPermission(override val authority: String) : Permission {
    READ("{{prefix}}:account:read"),
    CREATE("{{prefix}}:account:create"),
    UPDATE("{{prefix}}:account:update"),
}

@Configuration
class AccountPermissionsConfiguration {
    // PermissionRegistry validates at boot that every @HasAuthority value and every
    // role_permissions.authority row is declared in exactly one module's set.
    @Bean fun accountPermissions() = PermissionSet(AccountPermission.entries)
}
```

Each module declares its own `PermissionSet` bean next to its enum. Collecting them in `platform` would make `platform` depend on every module while every module depends on `platform`, a cycle `ModularityTest` rejects.

**`account/api/AccountError.kt`** — in `api/` so a caller scoped to `account :: api` can catch or rethrow it

```kotlin
package {{pkg}}.account.api

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
import java.util.UUID

enum class AccountError(override val code: String, override val status: Int) : ErrorType {
    NOT_FOUND("account.not_found", 404),
    EMAIL_TAKEN("account.email_taken", 409),
    SUSPENDED("account.suspended", 422),
    STALE("account.stale", 409),
}

class AccountNotFound(id: UUID) : PlatformException(AccountError.NOT_FOUND, properties = mapOf("accountId" to id))
class EmailTaken(email: String) : PlatformException(AccountError.EMAIL_TAKEN, properties = mapOf("email" to email))
class StaleAccount(id: UUID) : PlatformException(AccountError.STALE, properties = mapOf("accountId" to id))
```

`platform-web` renders any `PlatformException` as RFC 9457: `status` and `code` from the `ErrorType`, `detail` from `ErrorType.message` (derived from the code — `account.not_found` → "Not found" — override `message` in the enum only when a better sentence is worth it), plus `traceId`, `timestamp` and the `properties` map. Never catch these in controllers.

**`account/api/AccountApi.kt`** — what other modules may use

```kotlin
package {{pkg}}.account.api

import java.util.UUID

data class AccountSummary(val id: UUID, val email: String, val displayName: String)

interface AccountApi {
    fun find(id: UUID): AccountSummary?
}
```

**`account/events/AccountCreated.kt`**

```kotlin
package {{pkg}}.account.events

import hu.gergoimre.platform.core.event.DomainEvent
import java.time.Instant
import java.util.UUID

data class AccountCreated(
    override val eventId: UUID, override val occurredAt: Instant, override val version: Int = 1,
    val accountId: UUID, val email: String,
) : DomainEvent
```

**`account/web/AccountController.kt`**

```kotlin
package {{pkg}}.account.web

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.web.etag.ETagSupport
import hu.gergoimre.platform.web.idempotency.RequiresIdempotencyKey
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import {{pkg}}.account.internal.Account
import {{pkg}}.account.internal.AccountService

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController(private val accounts: AccountService) {

    @PostMapping
    @HasAuthority("{{prefix}}:account:create")
    @RequiresIdempotencyKey
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody body: CreateAccountRequest, principal: AppPrincipal): AccountResponse =
        accounts.create(body.email, body.displayName, createdBy = principal.subject).toResponse()

    @GetMapping("/{id}")
    @HasAuthority("{{prefix}}:account:read")
    fun get(@PathVariable id: UUID): ResponseEntity<AccountResponse> {
        val account = accounts.get(id)
        return ResponseEntity.ok().eTag(ETagSupport.toETag(account.version)).body(account.toResponse())
    }

    @PatchMapping("/{id}")
    @HasAuthority("{{prefix}}:account:update")
    fun update(@PathVariable id: UUID, @Valid @RequestBody body: UpdateAccountRequest, request: HttpServletRequest): AccountResponse {
        ETagSupport.requireIfMatch(request, accounts.get(id).version, required = true)   // 428 without If-Match, 409 when stale
        return accounts.rename(id, body.displayName).toResponse()
    }

    @GetMapping
    @HasAuthority("{{prefix}}:account:read")
    fun list(@RequestParam(required = false) cursor: String?, @RequestParam(defaultValue = "50") size: Int): PageResponse<AccountResponse> =
        accounts.list(cursor, size.coerceIn(1, MAX_PAGE_SIZE)).let { PageResponse(it.items.map { a -> a.toResponse() }, it.nextCursor) }

    private companion object { const val MAX_PAGE_SIZE = 200 }
}

data class CreateAccountRequest(@field:Email val email: String, @field:Size(min = 1, max = 120) val displayName: String)
data class UpdateAccountRequest(@field:Size(min = 1, max = 120) val displayName: String)
data class AccountResponse(val id: UUID, val email: String, val displayName: String, val status: String)
data class PageResponse<T>(val items: List<T>, val nextCursor: String?)

private fun Account.toResponse() = AccountResponse(id, email, displayName, status.name)
```

- Request DTOs: `@field:`-targeted Bean Validation, no defaults for required fields.
- Responses are DTOs, never jOOQ records or domain objects. `toResponse()` is a private extension in the same file.
- A `Money` field in a DTO needs no mapping: platform-web writes it as `{"amount":"10.00","currency":"EUR"}`.
- Path `/api/v1/<plural>`; breaking changes go to `/api/v2`, never a modified v1.

**`account/internal/Account.kt`**

```kotlin
package {{pkg}}.account.internal

import java.time.Instant
import java.util.UUID

enum class AccountStatus { ACTIVE, SUSPENDED }

data class Account(
    val id: UUID,
    val email: String,
    val displayName: String,
    val status: AccountStatus,
    val createdBy: String,
    val createdAt: Instant,
    val version: Long,
) {
    companion object {
        fun new(id: UUID, email: String, displayName: String, createdBy: String, now: Instant) =
            Account(id, email, displayName, AccountStatus.ACTIVE, createdBy, now, version = 0)
    }
}
```

**`account/internal/AccountService.kt`**

```kotlin
package {{pkg}}.account.internal

import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID
import {{pkg}}.account.api.AccountNotFound
import {{pkg}}.account.api.EmailTaken
import {{pkg}}.account.api.AccountApi
import {{pkg}}.account.api.AccountSummary
import {{pkg}}.account.events.AccountCreated
import {{pkg}}.platform.Ids

@Service
class AccountService(
    private val repository: AccountRepository,
    private val welcomeEmails: WelcomeEmailRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : AccountApi {

    @Transactional
    fun create(email: String, displayName: String, createdBy: String): Account {
        if (repository.existsByEmail(email)) throw EmailTaken(email)
        val account = repository.insert(Account.new(Ids.newId(clock), email, displayName, createdBy, clock.instant()))
        repository.grantRole(subject = email, role = "member")
        welcomeEmails.queue(account.id, email, clock.instant())   // sent and retried by SendWelcomeEmailsJob (§8)
        events.publishEvent(AccountCreated(Ids.newId(clock), clock.instant(), accountId = account.id, email = email))
        return account
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): Account = repository.findById(id) ?: throw AccountNotFound(id)

    @Transactional
    fun rename(id: UUID, displayName: String): Account = repository.update(get(id).copy(displayName = displayName), clock.instant())

    @Transactional(readOnly = true)
    fun list(cursor: String?, size: Int): Page<Account> = repository.list(cursor, size)

    override fun find(id: UUID): AccountSummary? = repository.findById(id)?.let { AccountSummary(it.id, it.email, it.displayName) }
}
```

**`account/internal/AccountRepository.kt`** — jOOQ, keyset paging

```kotlin
package {{pkg}}.account.internal

import hu.gergoimre.platform.core.paging.Cursor
import hu.gergoimre.platform.core.paging.CursorCodec
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.account.api.StaleAccount
import {{pkg}}.platform.generated.jooq.tables.records.AccountsRecord
import {{pkg}}.platform.generated.jooq.tables.references.ACCOUNTS
import {{pkg}}.platform.generated.jooq.tables.references.USER_ROLES

@Repository
class AccountRepository(private val dsl: DSLContext, private val cursors: CursorCodec) {

    fun findById(id: UUID): Account? = dsl.selectFrom(ACCOUNTS).where(ACCOUNTS.ID.eq(id)).fetchOne()?.toDomain()

    fun existsByEmail(email: String): Boolean = dsl.fetchExists(ACCOUNTS, ACCOUNTS.EMAIL.eq(email))

    fun insert(a: Account): Account = dsl.insertInto(ACCOUNTS)
        .set(ACCOUNTS.ID, a.id).set(ACCOUNTS.EMAIL, a.email).set(ACCOUNTS.DISPLAY_NAME, a.displayName)
        .set(ACCOUNTS.STATUS, a.status.name).set(ACCOUNTS.CREATED_BY, a.createdBy)
        .set(ACCOUNTS.CREATED_AT, a.createdAt.toDb()).set(ACCOUNTS.UPDATED_AT, a.createdAt.toDb())
        .returning().fetchSingle().toDomain()

    /** Optimistic lock: only the row still at [Account.version] is updated, else [StaleAccount] (409). */
    fun update(a: Account, now: Instant): Account = dsl.update(ACCOUNTS)
        .set(ACCOUNTS.DISPLAY_NAME, a.displayName).set(ACCOUNTS.STATUS, a.status.name)
        .set(ACCOUNTS.UPDATED_AT, now.toDb()).set(ACCOUNTS.VERSION, ACCOUNTS.VERSION.plus(1))
        .where(ACCOUNTS.ID.eq(a.id)).and(ACCOUNTS.VERSION.eq(a.version))
        .returning().fetchOne()?.toDomain() ?: throw StaleAccount(a.id)

    fun grantRole(subject: String, role: String) {
        dsl.insertInto(USER_ROLES).set(USER_ROLES.SUBJECT, subject).set(USER_ROLES.ROLE_NAME, role).onConflictDoNothing().execute()
    }

    fun list(cursor: String?, size: Int): Page<Account> {
        val after = cursor?.let { cursors.decode(Cursor(it)) }
        val condition = if (after == null) {
            DSL.noCondition()
        } else {
            val createdAt = Instant.parse(after.getValue("t")).toDb()
            DSL.row(ACCOUNTS.CREATED_AT, ACCOUNTS.ID).gt(createdAt, UUID.fromString(after.getValue("id")))
        }
        val rows = dsl.selectFrom(ACCOUNTS).where(condition)
            .orderBy(ACCOUNTS.CREATED_AT, ACCOUNTS.ID).limit(size + 1)
            .fetch { it.toDomain() }
        val page = rows.take(size)
        if (rows.size <= size) return Page(page, null)
        val last = page.last()
        return Page(page, cursors.encode(mapOf("t" to last.createdAt.toString(), "id" to last.id.toString())).token)
    }

    // version has a DEFAULT, so jOOQ types it nullable even though the column is NOT NULL
    private fun AccountsRecord.toDomain() =
        Account(id, email, displayName, AccountStatus.valueOf(status), createdBy, createdAt.toInstant(), checkNotNull(version))

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}

data class Page<T>(val items: List<T>, val nextCursor: String?)
```

`CursorCodec` is not auto-configured: `platform/web/PagingConfiguration.kt` ([§5](05-platform-wiring.md)) declares it from the secret `app.paging.cursor-key`. A tampered cursor is rendered by the library as 400 `paging.invalid_cursor`.

Listeners in other modules react to events with `@ApplicationModuleListener` (async, after commit, persisted by the Modulith JDBC registry, retried by state, [§7](07-events.md)). A listener that needs slow or retryable work writes a pending row in its own module's table, and a job does the work ([§8](08-background-work.md)).

## Next steps

- [07. Events](07-events.md): synchronous calls, domain events, recovery and retention.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Return errors as problem details](../guides/errors-and-problems.md): how a module's `ErrorType` reaches the client.
