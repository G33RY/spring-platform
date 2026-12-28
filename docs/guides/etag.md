# Prevent lost updates with ETags

Module: `platform-web` (`hu.gergoimre.platform.web.etag`).

When two clients edit the same resource, one save silently overwrites the other.
`ETagSupport` is a small, direct helper for the standard HTTP `If-Match` optimistic
locking pattern, with no bigger concurrency framework.

On this page you'll send an ETag on a read, require `If-Match` on a write, and make the
check-then-write atomic.

## How

The real endpoint below is from [`examples/single-tenant`](../../examples/single-tenant)
— it compiles as part of this repository's own build, and
[`SettingsControllerTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/SettingsControllerTest.kt)
exercises both the success and conflict paths against it.

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/SettingsController.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.web.etag.ETagSupport
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.atomic.AtomicReference

/**
 * Demonstrates ETagSupport's If-Match optimistic-locking pattern - see
 * docs/guides/etag.md. An in-memory "settings" resource with a version counter stands
 * in for a real, database-backed one.
 */
@RestController
@RequestMapping("/api/v1")
class SettingsController {
    private val settings = AtomicReference(Settings(version = 1, message = "Welcome"))

    @GetMapping("/settings")
    @HasAuthority("app:settings:manage")
    fun get(): ResponseEntity<SettingsResponse> {
        val current = settings.get()
        return ResponseEntity
            .ok()
            .header(HttpHeaders.ETAG, ETagSupport.toETag(current.version))
            .body(SettingsResponse(current.message))
    }

    @PutMapping("/settings")
    @HasAuthority("app:settings:manage")
    fun update(
        @RequestBody request: UpdateSettingsRequest,
        httpRequest: HttpServletRequest,
    ): SettingsResponse {
        while (true) {
            val current = settings.get()
            // required: a write without If-Match is a 428, never a blind overwrite.
            ETagSupport.requireIfMatch(httpRequest, current.version, required = true)
            val updated = Settings(version = current.version + 1, message = request.message)
            if (settings.compareAndSet(current, updated)) {
                return SettingsResponse(updated.message)
            }
            // Another writer won the race between our read and our write - requireIfMatch
            // on the next loop iteration sees the new version and throws
            // ETagMismatchException, the same 409 a sequential stale write gets.
        }
    }
}

private data class Settings(
    val version: Long,
    val message: String,
)

data class SettingsResponse(
    val message: String,
)

data class UpdateSettingsRequest(
    val message: String,
)
```

```kotlin
object ETagSupport {
    fun toETag(version: Any): String                                    // "\"$version\""
    // throws ETagMismatchException on mismatch; ETagRequiredException if required and absent
    fun requireIfMatch(request: HttpServletRequest, currentVersion: Any, required: Boolean = false)
}
```

`version` can be anything with a stable `toString()` — a row-version `Long`, a hash, a
timestamp. `toETag(42)` produces `"42"` (quoted, per the HTTP ETag spec).

## Configuration

None — `ETagSupport` is a plain Kotlin `object`, called directly. No bean, no property.

## Behaviour under failure

| `If-Match` header | Behaviour |
| --- | --- |
| Absent, `required = false` (default) | **No exception** — treated as unconditional. |
| Absent, `required = true` | Throws `ETagRequiredException` → `428 Precondition Required`, `code=web.etag.if_match_required`, with `expectedETag`. Use it for a write that must never overwrite blindly. |
| `*` | Always passes, regardless of the current version. |
| Matches `toETag(currentVersion)` | Passes. |
| Doesn't match | Throws `ETagMismatchException` → renders as `409 Conflict` via [`FrameworkExceptionHandler`](errors-and-problems.md), `code=web.etag.version_mismatch`. |

```json
HTTP/1.1 409 Conflict
Content-Type: application/problem+json

{
  "type": "about:blank",
  "title": "Conflict",
  "status": 409,
  "code": "web.etag.version_mismatch",
  "timestamp": "2026-08-28T12:00:00Z",
  "detail": "The resource has been modified since it was last read",
  "expectedETag": "\"42\"",
  "providedIfMatch": "\"41\""
}
```

`ETagMismatchException` is a `PlatformException` — it carries `expectedETag`/`providedIfMatch`
as `properties`, so you get both values on the wire for free with no extra handling code.

### The check-then-write race

> [!WARNING]
> `requireIfMatch` only checks — it does not itself make your read-modify-write atomic.
> Between reading `currentVersion` and writing your update, a concurrent writer can slip
> in and change the resource, and a naive `get(); check; set()` sequence lets both
> writers succeed (the exact lost update the pattern exists to prevent).

`SettingsController` above guards against this with a compare-and-swap retry loop around
the whole read-check-write sequence — `settings.compareAndSet(current, updated)`. A
losing writer's *next* loop iteration re-reads the now-current version, and
`requireIfMatch` throws `ETagMismatchException` for it too, the same `409` a sequential
stale write gets.

Do the same for a real, database-backed resource: an `UPDATE ... WHERE version = ?`
guarded on the version you read (checking the affected-row count), not a plain `SELECT`
then `UPDATE`.

## Testing it

Unit-level, directly against `ETagSupport` — the real test from
[`ETagSupportTest`](../../platform-web/src/test/kotlin/hu/gergoimre/platform/web/etag/ETagSupportTest.kt):

<!-- include: platform-web/src/test/kotlin/hu/gergoimre/platform/web/etag/ETagSupportTest.kt#L67-L77 -->
```kotlin
    @Test
    fun `a mismatched If-Match header throws ETagMismatchException with the version details`() {
        val request = MockHttpServletRequest()
        request.addHeader(HttpHeaders.IF_MATCH, "\"41\"")

        val exception =
            catchThrowableOfType(ETagMismatchException::class.java) { ETagSupport.requireIfMatch(request, 42) }

        assertThat(exception.errorType).isEqualTo(ETagError.VERSION_MISMATCH)
        assertThat(exception.properties).isEqualTo(mapOf("expectedETag" to "\"42\"", "providedIfMatch" to "\"41\""))
    }
```

Full-stack, against the real `SettingsController` above — the real test from
[`SettingsControllerTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/SettingsControllerTest.kt):

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/SettingsControllerTest.kt#L66-L81 -->
```kotlin
    @Test
    fun `a write with a stale If-Match is rejected as a version conflict`() {
        val put =
            client
                .put()
                .uri("/api/v1/settings")
                .headers(::authenticate)
                .header(HttpHeaders.IF_MATCH, "\"999\"")
                .contentType(MediaType.APPLICATION_JSON)
                .body("""{"message":"Updated"}""")
                .exchange()
                .returnResult<String>()

        assertThat(put.status).isEqualTo(HttpStatus.CONFLICT)
        assertThat(put.responseBody).contains("web.etag.version_mismatch")
    }
```

And the concurrency proof — two threads racing the same valid `If-Match`, exactly one wins:

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/SettingsControllerTest.kt#L99-L132 -->
```kotlin
    @Test
    fun `two concurrent writes with the same valid If-Match - only one succeeds`() {
        val get =
            client
                .get()
                .uri("/api/v1/settings")
                .headers(::authenticate)
                .exchange()
                .returnResult<String>()
        val etag = checkNotNull(get.responseHeaders.eTag)
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)

        val results =
            listOf(1, 2)
                .map {
                    executor.submit<HttpStatusCode> {
                        barrier.await()
                        client
                            .put()
                            .uri("/api/v1/settings")
                            .headers(::authenticate)
                            .header(HttpHeaders.IF_MATCH, etag)
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("""{"message":"Concurrent"}""")
                            .exchange()
                            .returnResult<String>()
                            .status
                    }
                }.map { it.get() }
        executor.shutdown()

        assertThat(results).containsExactlyInAnyOrder(HttpStatus.OK, HttpStatus.CONFLICT)
    }
```

## Gotchas

- `requireIfMatch` doesn't read or set any header on the *response* — pairing `toETag`
  on your `GET` handler with `requireIfMatch` on your `PUT`/`PATCH`/`DELETE` handler is
  your responsibility; nothing wires them together automatically.
- A missing `If-Match` is **not** an error by default — if your API contract requires
  conditional writes always, check for the header's presence explicitly before calling
  `requireIfMatch`, since a client that omits it entirely sails through unconditionally
  otherwise.

## Next steps

- [Make a POST safe to retry](idempotency.md): the other half of safe writes.
- [Return errors as problem details](errors-and-problems.md): how the `409` and `428`
  problems are rendered.
- [Test your application](../testing.md): the general test patterns.
