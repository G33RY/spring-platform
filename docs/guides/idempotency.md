# Make a POST safe to retry

Module: `platform-web` (`hu.gergoimre.platform.web.idempotency`).

A client that retries a `POST` after a timeout can double-charge a card or create a
duplicate order. spring-platform handles the
[IETF `draft-ietf-httpapi-idempotency-key-header`](https://www.ietf.org/archive/id/draft-ietf-httpapi-idempotency-key-header-latest.html)
`Idempotency-Key` in one servlet filter, so no write handler reimplements dedupe-and-replay.

Here you'll require a key, see what each retry gets back, and purge expired keys.

## Concepts

```mermaid
flowchart TD
    A[Request arrives] --> B{Idempotency-Key header present?}
    B -- no --> C["400 request.idempotency_key_required if @RequiresIdempotencyKey, else proceed with no dedupe"]
    B -- yes --> D[store.begin scope, requestHash, ttl]
    D --> E[act on the result: see the table below]
```

| `store.begin` returns | What happens |
| --- | --- |
| `Began` | The handler runs and its response is captured. Status `< 500` (a `404` from your handler included): `store.complete` caches the response as `COMPLETED`. Status `>= 500`, or it throws: `store.release`, so a retry with the same key reprocesses from scratch and a transient failure never locks the key. |
| `InProgress` | `409 request.idempotency_in_progress` |
| `Completed`, same hash | The stored response is replayed: status, the headers that describe the result (see [Replay](#replay)), content type, and body byte-for-byte, plus `Idempotent-Replayed: true`. The handler method does **not** run again. |
| `Completed`, different hash | `422 request.idempotency_payload_mismatch` |

The dedupe key is a triple: **`(Idempotency-Key header, the caller as kind:subject, resolved endpoint)`**
— the same key from two different callers (a human and a service client with the same
subject included), or against two different endpoints, never collides. Within that
scope the request is fingerprinted by its **method, path, query string and body**, so
reusing a key for a different request is a `422`, never a replay of another request's
response.

> [!IMPORTANT]
> **Only signed-in callers are deduplicated.** A request with no `AppPrincipal` (an
> endpoint you opened with `platform.security.api.public-paths`, say) has no one to scope
> a key to, so the filter lets it through without storing or replaying anything. An
> endpoint marked `@RequiresIdempotencyKey` still answers `400` when the header is
> missing.

## How

The real endpoint below is from [`examples/single-tenant`](../../examples/single-tenant).
It compiles as part of this repository's own build, and
[`OrdersControllerTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt)
exercises every case on this page against it.

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersController.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.web.idempotency.RequiresIdempotencyKey
import io.micrometer.observation.annotation.Observed
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.ConcurrentHashMap

/**
 * Demonstrates the Idempotency-Key filter on a write endpoint - see
 * docs/guides/idempotency.md - and the PlatformException error contract - see
 * docs/guides/errors-and-problems.md. A real charge would call out to a payment
 * provider; this one just tracks charges in-memory, to keep the example self-contained.
 */
@RestController
@RequestMapping("/api/v1")
class OrdersController {
    private val charges = ConcurrentHashMap<String, ChargeResponse>()

    @PostMapping("/orders/{id}/charge")
    @HasAuthority("app:orders:charge")
    @RequiresIdempotencyKey
    @Observed(name = "orders.charge", contextualName = "charging-order")
    fun charge(
        @PathVariable id: String,
        @RequestBody request: ChargeRequest,
    ): ChargeResponse {
        if (request.amount <= 0) {
            throw PlatformException(OrderError.INVALID_AMOUNT)
        }
        val response = ChargeResponse(orderId = id, amount = request.amount, status = "CHARGED")
        charges[id] = response
        return response
    }

    @GetMapping("/orders/{id}")
    @HasAuthority("app:orders:charge")
    fun get(
        @PathVariable id: String,
    ): ChargeResponse {
        val charge = charges[id]
        if (charge != null) return charge
        throw PlatformException(OrderError.NOT_FOUND, properties = mapOf("orderId" to id))
    }
}

private const val HTTP_NOT_FOUND = 404
private const val HTTP_UNPROCESSABLE_ENTITY = 422

/** This app's own domain error catalogue - see docs/guides/errors-and-problems.md. */
enum class OrderError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    NOT_FOUND("orders.not_found", HTTP_NOT_FOUND),
    INVALID_AMOUNT("orders.invalid_amount", HTTP_UNPROCESSABLE_ENTITY) {
        override val message = "Charge amount must be positive"
    },
}

data class ChargeRequest(
    val amount: Int,
)

data class ChargeResponse(
    val orderId: String,
    val amount: Int,
    val status: String,
)
```

```bash
curl -X POST /api/v1/orders/1/charge -H "Authorization: Bearer $TOKEN" -H "Idempotency-Key: 6f8a..." -H "Content-Type: application/json" -d '{"amount":1000}'
```

Without `@RequiresIdempotencyKey` (on a method or a whole controller class), a request
missing the header proceeds with no dedupe or replay.

## Configuration

Every `platform.web.idempotency.*` property (`enabled`, `ttl`, `max-body-size` and the
`purge.*` settings) is listed with its type and default in the
[configuration reference](../reference/configuration.md#platformweb-platform-web).

> [!WARNING]
> Activation requires a `JdbcTemplate` bean on the context (typically via
> `spring-boot-starter-jdbc` plus a configured `DataSource`). No `JdbcTemplate` means no
> `IdempotencyStore`, which means the filter never registers, and
> `@RequiresIdempotencyKey` endpoints silently accept requests with no key.

The filter also needs a servlet web
application: a non-web run (`spring.main.web-application-type=none`) has no requests to
filter and starts without it. Confirm activation by checking for the
`idempotencyKeyFilter` bean (e.g. via the `beans` actuator endpoint or the
`ConditionEvaluationReport` printed at `DEBUG` with `debug=true`).

## Behaviour under failure

| Situation | Response | Notes |
| --- | --- | --- |
| Header missing, endpoint requires one | `400`, `code=request.idempotency_key_required` | |
| Header longer than 255 characters | `400`, `code=request.idempotency_key_too_long` | Nothing is stored. A UUID is 36. |
| Non-multipart body larger than `max-body-size` | `413`, `code=request.idempotency_payload_too_large` | Checked against `Content-Length` first, then while reading, so a body with no declared length is cut off at the limit too. Nothing is stored. |
| Same key, concurrent in-flight request | `409`, `code=request.idempotency_in_progress` | Insert-first against a DB unique constraint — the race loser reads back `InProgress`. |
| Same key, **different** request (method, path, query string or body) | `422`, `code=request.idempotency_payload_mismatch` | One SHA-256 hash covers the method, path and query string, then the body: the raw bytes for most bodies, each parsed part's name, filename, media type, size and bytes for multipart, and the parsed fields for a form post. |

The problems above are `IdempotencyError` constants, so a `ProblemDetailLocalizer`
translates their `detail` like any other error's (see
[Errors and Problems](errors-and-problems.md#localizing-detail)).

A completed, failed or replayed attempt behaves as the [`store.begin` table](#concepts)
says.

### Replay

A replay repeats only the headers that describe the result itself: `Location`, `ETag`,
`Last-Modified`, `Content-Location`, `Content-Language`, `Content-Disposition`, `Link`
and `Retry-After`, plus the content type.

Everything else, such as security headers, CORS headers, `Cache-Control`, `Vary`,
`Set-Cookie` and your own custom headers, is not stored. The filters that wrote it the
first time write it fresh for the retry, and repeating it would duplicate it (two
`Access-Control-Allow-Origin` values break CORS) or hand it to a request it was not
meant for. Return anything a client needs on a replay in the body or one of the headers
above.

### TTL and eviction

Default TTL is 24 hours. Eviction is **purely lazy and scoped**: every `begin` first
deletes expired rows for that exact `(key, caller, endpoint)` triple, never a table-wide
sweep. An expired key nobody retries stays until the opt-in
[scheduled purge](#purging-expired-keys) deletes it.

## Custom `IdempotencyStore` implementations

```kotlin
interface IdempotencyStore {
    fun begin(scope: IdempotencyScope, requestHash: String, now: Instant, ttl: Duration): IdempotencyBeginResult
    fun complete(scope: IdempotencyScope, response: StoredResponse, now: Instant)
    fun release(scope: IdempotencyScope)
}
```

`begin` **must** atomically claim the scope — a DB unique constraint (as
`JdbcIdempotencyStore` uses), a Redis `SETNX`, or equivalent: exactly one caller ever
receives `Began` for a given scope concurrently. Register your own `IdempotencyStore`
bean (`@ConditionalOnMissingBean(IdempotencyStore::class)` backs off) to replace the JDBC
one, e.g. with Redis for a deployment with no relational database.

## The JDBC store

`JdbcIdempotencyStore` is the shipped implementation, backed by the `idempotency_keys`
table (see [`docs/reference/schema.md`](../reference/schema.md)). Auto-registered
whenever a `JdbcTemplate` bean exists and no other `IdempotencyStore` bean is present.

## Purging expired keys

Lazy eviction alone lets the table grow with every key nobody retries. Turn on the
scheduled purge to bound it:

```yaml
platform:
  web:
    idempotency:
      purge:
        enabled: true
        retention: 7d   # keep expired rows a week, e.g. for support questions; default 0s
        interval: 1h    # default
```

`IdempotencyKeyPurger` runs once when the application starts and then every `interval`
on its own thread, deleting rows whose `expires_at` is at least `retention` in the past
by the application's `Clock`.

- It deletes in batches of 1,000 rows (by the `idx_idempotency_expires_at` index), at
  most 100,000 per run, so a large backlog clears over several runs instead of holding
  one long transaction.
- Batches use `FOR UPDATE SKIP LOCKED`, so every replica can run the purge at once
  without waiting on each other; no leader election is needed.
- Each statement has a 30-second timeout. A failed run is logged at `WARN` and the next
  one runs on schedule.

It purges `idempotency_keys` only: with a custom `IdempotencyStore`, leave it off and
expire keys in that store. To purge from your own scheduler, keep it off and call
`IdempotencyKeyPurger(...).purgeExpired()`.

## Testing it

Full-stack tests against the real `OrdersController` above, from
[`OrdersControllerTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt):

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt#L42-L71 -->
```kotlin
    private fun charge(
        orderId: String,
        token: String,
        body: String,
        idempotencyKey: String?,
    ): EntityExchangeResult<String> =
        client
            .post()
            .uri("/api/v1/orders/{id}/charge", orderId)
            .headers { headers ->
                headers.setBearerAuth(token)
                idempotencyKey?.let { headers.set("Idempotency-Key", it) }
            }.contentType(MediaType.APPLICATION_JSON)
            .body(body)
            .exchange()
            .returnResult<String>()

    @Test
    fun `a retry with the same key and body replays the original response`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val key = UUID.randomUUID().toString()

        val first = charge("1", token, """{"amount":1000}""", key)
        assertThat(first.status).isEqualTo(HttpStatus.OK)

        val second = charge("1", token, """{"amount":1000}""", key)
        assertThat(second.status).isEqualTo(HttpStatus.OK)
        assertThat(second.responseHeaders.getFirst("Idempotent-Replayed")).isEqualTo("true")
        assertThat(second.responseBody).isEqualTo(first.responseBody)
    }
```

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt#L73-L83 -->
```kotlin
    @Test
    fun `the same key with a different body is rejected as a payload mismatch`() {
        val token = localTokenMinter.mintForHuman("demo@example.com")
        val key = UUID.randomUUID().toString()

        charge("2", token, """{"amount":1000}""", key)
        val second = charge("2", token, """{"amount":2000}""", key)

        assertThat(second.status).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT)
        assertThat(second.responseBody).contains("request.idempotency_payload_mismatch")
    }
```

The same test class also covers a missing-key `400` and a missing-authority `403`. For
controlling *time* in a test (TTL expiry, key rotation), see
[Clock discipline](clock.md#mutableclock-in-tests) and [Testing](../testing.md).

## Gotchas

- `@RequiresIdempotencyKey` on a controller **class** covers every endpoint in it —
  including ones you might not have intended to require the header for. Prefer
  method-level for anything but a controller that is entirely idempotent-write
  endpoints.
- For most requests, the payload-mismatch check is a byte-for-byte SHA-256
  hash, not semantic JSON equality — `{"a":1,"b":2}` and `{"b":2,"a":1}` hash
  differently and trigger `422` even though they're the "same" request logically.
- Multipart requests are parsed by the servlet container before hashing. The filter
  streams each part's name, filename, media type, size, and bytes into the hash, so a
  retry may use a different multipart boundary without becoming a payload mismatch.
- For a request that is neither multipart nor a form post, the filter reads the body (up
  to `max-body-size`) and wraps it in a custom `CachedBodyHttpServletRequest` so
  `@RequestBody` deserialization downstream still works.
- A form post (`application/x-www-form-urlencoded`) is hashed from the fields the
  container parsed and continues as the original request, so `@RequestParam` still sees
  them.
- Multipart requests continue downstream as the original, already-parsed request,
  allowing `@RequestPart` and `MultipartFile` resolution to work normally. If the
  container cannot parse the multipart body (size limits exceeded, malformed body), the
  filter skips idempotency handling for that request and lets Spring's normal multipart
  error handling respond (e.g. `413`); nothing is stored.

## Next steps

- [Prevent lost updates with ETags](etag.md): the other half of safe writes, for `PUT`.
- [Database schema](../reference/schema.md): the `idempotency_keys` table.
- [Replace an auto-configured bean](overriding-beans.md): plug in your own
  `IdempotencyStore`.
