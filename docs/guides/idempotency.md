# Idempotency

Module: `platform-web` (`com.g33ry.platform.web.idempotency`).

## Why

A client retries a `POST` after a timeout — did the first request actually succeed? Without
idempotency handling, a retry can double-charge a card or create a duplicate order. Rather
than every write handler reimplementing dedupe-and-replay, spring-platform makes
`Idempotency-Key` handling ([IETF `draft-ietf-httpapi-idempotency-key-header`](https://www.ietf.org/archive/id/draft-ietf-httpapi-idempotency-key-header-latest.html) shape) a
cross-cutting servlet filter.

## Concepts

```mermaid
flowchart TD
    A[Request arrives] --> B{Idempotency-Key header present?}
    B -- no --> C{"@RequiresIdempotencyKey?"}
    C -- yes --> D[400 request.idempotency_key_required]
    C -- no --> E[proceed normally, no dedupe]
    B -- yes --> F[store.begin scope, requestHash, ttl]
    F -- Began --> G[run handler, capture response]
    G -- status < 500 --> H[store.complete: cache response]
    G -- status >= 500 or throws --> I[store.release: key stays retryable]
    F -- InProgress --> J[409 request.idempotency_in_progress]
    F -- "Completed, same hash" --> K[replay stored response, Idempotent-Replayed: true]
    F -- "Completed, different hash" --> L[422 request.idempotency_payload_mismatch]
```

The dedupe key is a triple: **`(Idempotency-Key header, caller's AppPrincipal.subject or "anonymous", resolved endpoint)`**
— the same key from two different callers, or against two different endpoints, never
collides.

## How

```kotlin
@RestController
class OrdersController {
    @PostMapping("/orders/{id}/charge")
    @RequiresIdempotencyKey
    fun charge(@PathVariable id: String, @RequestBody request: ChargeRequest): ChargeResponse { /* ... */ }
}
```

```bash
curl -X POST /orders/1/charge -H "Idempotency-Key: 6f8a..." -d '{"amount":1000}'
```

Without `@RequiresIdempotencyKey`, a request missing the header simply proceeds with no
dedupe/replay applied at all — the filter only *requires* the header where you've said
it must be present. `@RequiresIdempotencyKey` targets a method or a whole controller
class.

## Configuration

| Property | Type | Default | Effect |
| --- | --- | --- | --- |
| `platform.web.idempotency.enabled` | `Boolean` | `true` | `false` disables the filter bean entirely. |
| `platform.web.idempotency.ttl` | `Duration` | `PT24H` | How long a completed record may still be matched. |

Activation requires a `JdbcTemplate` bean on the context (typically via
`spring-boot-starter-jdbc` plus a configured `DataSource`) — no `JdbcTemplate` means no
`IdempotencyStore`, which means the filter never registers, and `@RequiresIdempotencyKey`
endpoints silently accept requests with no key. Confirm activation by checking for the
`idempotencyKeyFilter` bean (e.g. via the `beans` actuator endpoint or the
`ConditionEvaluationReport` printed at `DEBUG` with `debug=true`).

## Behaviour under failure

| Situation | Response | Notes |
| --- | --- | --- |
| Header missing, endpoint requires one | `400`, `code=request.idempotency_key_required` | |
| Same key, concurrent in-flight request | `409`, `code=request.idempotency_in_progress` | Insert-first against a DB unique constraint — the race loser reads back `InProgress`. |
| Same key, **different** request body | `422`, `code=request.idempotency_payload_mismatch` | Body compared by SHA-256 hash of the raw bytes, not structural JSON equality. |
| Same key, same body, prior attempt completed | Original response replayed | Status, headers (minus hop-by-hop ones), content type, and body byte-for-byte; adds `Idempotent-Replayed: true`. The handler method does **not** run again. |
| Handler returns `< 500` | Response cached as `COMPLETED` | Including 4xx client errors from your own handler — a `404` gets replayed too. |
| Handler returns `>= 500`, or throws | Key **released**, not poisoned | A retry with the same key reprocesses from scratch — a transient failure never permanently locks the key. |

### Replay

Every response header is replayed **except** the hop-by-hop/connection-specific set:
`connection`, `keep-alive`, `transfer-encoding`, `content-length`, `content-type`
(handled separately), `date`, `set-cookie`, `upgrade`, `proxy-authenticate`,
`proxy-authorization`, `te`, `trailer`. A `Set-Cookie` from the original response is
never replayed; `Location`/`ETag` are.

### TTL and eviction

Default TTL is 24 hours. Eviction is **purely lazy and scoped**: every `begin` call
first deletes expired rows for that exact `(key, subject, endpoint)` triple — never a
table-wide sweep. There is **no scheduled cleanup job in this library**. A key nobody
ever retries after it expires is never evicted on its own; build your own periodic bulk
delete against the `idx_idempotency_expires_at` index (see
[`docs/reference/schema.md`](../reference/schema.md#idempotency_keys-platform-web)) if
you need bounded table growth — this is explicitly your responsibility, not the
library's.

## Custom `IdempotencyStore` implementations

```kotlin
interface IdempotencyStore {
    fun begin(scope: IdempotencyScope, requestHash: String, now: Instant, ttl: Duration): IdempotencyBeginResult
    fun complete(scope: IdempotencyScope, response: StoredResponse, now: Instant)
    fun release(scope: IdempotencyScope)
}
```

`begin` **must** atomically claim the scope — a DB unique constraint (as
`JdbcIdempotencyStore` uses), a Redis `SETNX`, or equivalent. The interface specifies
only the required outcome (exactly one caller ever receives `Began` for a given scope
concurrently), not a locking strategy. Register your own bean of type `IdempotencyStore`
(`@ConditionalOnMissingBean(IdempotencyStore::class)` backs off automatically) to replace
the JDBC implementation — e.g. a Redis-backed store for a deployment with no relational
database.

## The JDBC store

`JdbcIdempotencyStore` is the shipped implementation, backed by the `idempotency_keys`
table (see [`docs/reference/schema.md`](../reference/schema.md)). Auto-registered
whenever a `JdbcTemplate` bean exists and no other `IdempotencyStore` bean is present.

## Purge responsibility

Restated because it's easy to miss: this library evicts expired rows **only** for a
scope somebody retries. A row that's never retried after `expires_at` sits in the table
forever unless you clean it up yourself. Use the shipped `idx_idempotency_expires_at`
index for that job — this is explicitly stated in the DDL's own comment.

## Testing it

```kotlin
private lateinit var clock: MutableClock

@BeforeEach
fun setUp() {
    clock = MutableClock().apply { fixedAt(Instant.parse("2026-08-28T12:00:00Z")) }
}

@Test
fun `a retry with the same key and body replays the original response`() {
    val first = mockMvc.perform(post("/orders/1/charge").header("Idempotency-Key", "k1").content(body))
        .andExpect(status().isCreated).andReturn()
    val second = mockMvc.perform(post("/orders/1/charge").header("Idempotency-Key", "k1").content(body))
        .andExpect(status().isCreated)
        .andExpect(header().string("Idempotent-Replayed", "true"))
        .andReturn()
    assertThat(second.response.contentAsByteArray).isEqualTo(first.response.contentAsByteArray)
}

@Test
fun `an expired completed row is not replayed - a new attempt reprocesses`() {
    // ... seed a COMPLETED row via store.begin/store.complete at clock's current instant ...
    clock.advance(Duration.ofHours(24).plusSeconds(1))
    // ... the same key now reprocesses instead of replaying ...
}
```

See [Testing](../testing.md) for the general pattern of driving `MutableClock` across a
sequence of requests.

## Gotchas

- `@RequiresIdempotencyKey` on a controller **class** covers every endpoint in it —
  including ones you might not have intended to require the header for. Prefer
  method-level for anything but a controller that is entirely idempotent-write
  endpoints.
- The payload-mismatch check is a byte-for-byte SHA-256 hash, not semantic JSON equality
  — `{"a":1,"b":2}` and `{"b":2,"a":1}` hash differently and trigger `422` against each
  other even though they're the "same" request logically. Don't rely on key reuse across
  differently-serialized-but-equivalent bodies.
- The filter reads the request body fully to compute the hash, then wraps it in a
  custom `CachedBodyHttpServletRequest` so `@RequestBody` deserialization downstream
  still works — Spring's own `ContentCachingRequestWrapper` does **not** support this
  (it only caches bytes as they're consumed downstream, which would leave nothing for
  Jackson to read after the filter has already drained the stream).
