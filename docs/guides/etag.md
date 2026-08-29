# ETag / optimistic locking

Module: `platform-web` (`com.g33ry.platform.web.etag`).

## Why

Two clients read the same resource, both edit it, both save — one overwrite silently
wins and the other's changes vanish. `ETagSupport` gives you a small, direct helper for
the standard HTTP `If-Match`/optimistic-locking pattern, without pulling in a bigger
concurrency framework.

## How

The real endpoint below is from [`examples/single-tenant`](../../examples/single-tenant)
— it compiles as part of this repository's own build, and
[`SettingsControllerTest`](../../examples/single-tenant/src/test/kotlin/com/g33ry/platform/examples/singletenant/SettingsControllerTest.kt)
exercises both the success and conflict paths against it.

<!-- include: examples/single-tenant/src/main/kotlin/com/g33ry/platform/examples/singletenant/SettingsController.kt -->
```kotlin
package com.g33ry.platform.examples.singletenant

import com.g33ry.platform.security.authz.HasAuthority
import com.g33ry.platform.web.etag.ETagSupport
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
        val current = settings.get()
        ETagSupport.requireIfMatch(httpRequest, current.version)
        val updated = Settings(version = current.version + 1, message = request.message)
        settings.set(updated)
        return SettingsResponse(updated.message)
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
    fun requireIfMatch(request: HttpServletRequest, currentVersion: Any) // throws ETagMismatchException on mismatch
}
```

`version` can be anything with a stable `toString()` — a row-version `Long`, a hash, a
timestamp. `toETag(42)` produces `"42"` (quoted, per the HTTP ETag spec).

## Configuration

None — `ETagSupport` is a plain Kotlin `object`, called directly. No bean, no property.

## Behaviour under failure

| `If-Match` header | Behaviour |
| --- | --- |
| Absent | **No exception** — treated as unconditional. Enforce presence yourself (e.g. a manual header check before calling `requireIfMatch`) if a write must always be conditional. |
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

## Testing it

Unit-level, directly against `ETagSupport` — the real test from
[`ETagSupportTest`](../../platform-web/src/test/kotlin/com/g33ry/platform/web/etag/ETagSupportTest.kt):

<!-- include: platform-web/src/test/kotlin/com/g33ry/platform/web/etag/ETagSupportTest.kt#L38-L48 -->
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
[`SettingsControllerTest`](../../examples/single-tenant/src/test/kotlin/com/g33ry/platform/examples/singletenant/SettingsControllerTest.kt):

<!-- include: examples/single-tenant/src/test/kotlin/com/g33ry/platform/examples/singletenant/SettingsControllerTest.kt#L65-L83 -->
```kotlin
    @Test
    fun `a write with a stale If-Match is rejected as a version conflict`() {
        val headers =
            authHeaders().apply {
                contentType = MediaType.APPLICATION_JSON
                set(HttpHeaders.IF_MATCH, "\"999\"")
            }

        val put =
            restTemplate.exchange(
                "/api/v1/settings",
                HttpMethod.PUT,
                HttpEntity("""{"message":"Updated"}""", headers),
                String::class.java,
            )

        assertThat(put.statusCode).isEqualTo(HttpStatus.CONFLICT)
        assertThat(put.body).contains("web.etag.version_mismatch")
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
