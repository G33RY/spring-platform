# ETag / optimistic locking

Module: `platform-web` (`com.g33ry.platform.web.etag`).

## Why

Two clients read the same resource, both edit it, both save — one overwrite silently
wins and the other's changes vanish. `ETagSupport` gives you a small, direct helper for
the standard HTTP `If-Match`/optimistic-locking pattern, without pulling in a bigger
concurrency framework.

## How

```kotlin
@PutMapping("/accounts/{id}")
fun update(@PathVariable id: String, @RequestBody request: UpdateRequest, httpRequest: HttpServletRequest): AccountResponse {
    val account = accounts.findById(id)
    ETagSupport.requireIfMatch(httpRequest, account.version)
    val updated = accounts.save(account.copy(name = request.name, version = account.version + 1))
    return AccountResponse(updated).also { /* set response header: */ }
}

@GetMapping("/accounts/{id}")
fun get(@PathVariable id: String, response: HttpServletResponse): AccountResponse {
    val account = accounts.findById(id)
    response.setHeader(HttpHeaders.ETAG, ETagSupport.toETag(account.version))
    return AccountResponse(account)
}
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
  "traceId": null,
  "timestamp": "2026-08-28T12:00:00Z",
  "detail": "The resource has been modified since it was last read",
  "expectedETag": "\"42\"",
  "providedIfMatch": "\"41\""
}
```

`ETagMismatchException` is a `PlatformException` — it carries `expectedETag`/`providedIfMatch`
as `properties`, so you get both values on the wire for free with no extra handling code.

## Testing it

```kotlin
val request = MockHttpServletRequest()
request.addHeader(HttpHeaders.IF_MATCH, "\"41\"")
assertThatThrownBy { ETagSupport.requireIfMatch(request, 42) }
    .isInstanceOf(ETagMismatchException::class.java)
    .extracting { (it as ETagMismatchException).properties }
    .isEqualTo(mapOf("expectedETag" to "\"42\"", "providedIfMatch" to "\"41\""))
```

## Gotchas

- `requireIfMatch` doesn't read or set any header on the *response* — pairing `toETag`
  on your `GET` handler with `requireIfMatch` on your `PUT`/`PATCH`/`DELETE` handler is
  your responsibility; nothing wires them together automatically.
- A missing `If-Match` is **not** an error by default — if your API contract requires
  conditional writes always, check for the header's presence explicitly before calling
  `requireIfMatch`, since a client that omits it entirely sails through unconditionally
  otherwise.
