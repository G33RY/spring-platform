# Errors and Problems

Modules: `platform-core` (`ErrorType`, `PlatformException`), `platform-web` (`Problems`,
`FrameworkExceptionHandler`, Jackson defaults).

## Why

Every error a backend returns is either domain-specific ("this account was not found")
or generic ("your request body is malformed"). Without a shared shape, every project
invents its own JSON error envelope, and every client has to special-case it. spring-platform
renders **every** error — from a typo'd request body to an unhandled crash — as a single
[RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) `ProblemDetail`, and lets a
domain exception cross a module boundary (thrown in `platform-core`, rendered in
`platform-web`) without either side knowing the other's types.

## How

### Throwing a domain error

```kotlin
enum class AccountError(
    override val code: String,
    override val status: Int,
) : ErrorType {
    NOT_FOUND("account.not_found", 404),
}

throw PlatformException(AccountError.NOT_FOUND, properties = mapOf("accountId" to id))
```

You don't have to supply a message — `ErrorType.message` derives one from the code's
last dot-segment: `"account.not_found"` → `"Not found"` (underscores become spaces, only
the first character is capitalized). Override `message` on the enum constant when the
derived sentence isn't good enough:

```kotlin
enum class BillingError(
    override val code: String,
    override val status: Int,
    override val message: String,
) : ErrorType {
    RATE_LIMITED("billing.rate_limited", 429, "Too many requests — try again shortly"),
}
```

Only declare a subclass of `PlatformException` when a payload shape recurs at multiple
throw sites (see `InvalidCursorException`, `ETagMismatchException` in the platform
itself). A one-off error just throws `PlatformException(SomeError.CODE)` directly.

**`properties` goes to the wire verbatim.** Before adding one, ask: would I be happy to
see this map in a screenshot on a public forum? Never put internal state or another
user's data in it.

### What the client receives

`FrameworkExceptionHandler` (a `@RestControllerAdvice`) catches every `PlatformException`
and renders it through `Problems`:

```json
HTTP/1.1 404 Not Found
Content-Type: application/problem+json

{
  "type": "about:blank",
  "title": "Not Found",
  "status": 404,
  "detail": "Not found",
  "code": "account.not_found",
  "timestamp": "2026-08-28T12:00:00Z",
  "accountId": "42"
}
```

`code` and `timestamp` (from the injected `Clock`) are always present, and `traceId` is
present only when a `Tracer` bean reports a current span (Jackson's `NON_NULL` inclusion
drops it otherwise). The standard RFC 9457 `type`/`title`/`status` members that
`ProblemDetail.forStatusAndDetail` emits are always present; every entry in `properties` is copied onto the
body directly (`"accountId"` above). `detail` is `ErrorType.message`, which defaults to a
title-cased rendering of the code's last segment (`account.not_found` → `Not found`).

## Every status `FrameworkExceptionHandler` produces

| Exception | Status | `code` | `detail` | Notes |
| --- | --- | --- | --- | --- |
| `PlatformException` | `ex.errorType.status` | `ex.errorType.code` | `ex.message` (defaults to `errorType.message`) | Every `ex.properties` entry copied onto the body. Logged at `INFO`: `"Handled {code}"` — never the stack. |
| `MethodArgumentNotValidException` (Jakarta Validation) | 400 | `request.invalid` | `"Request validation failed"` | `violations`: `[{"field": ..., "message": ...}]`, one per failed field. |
| `HttpMessageNotReadableException` — malformed body, or a Kotlin non-null reference field missing entirely | 400 | `request.malformed` | `"Request body could not be read"` | `field` is set only when the cause is `MismatchedInputException` (the missing-Kotlin-field case) — joins the JSON path with `.`, e.g. `"name"`. Non-JSON bodies get no `field`. |
| `AccessDeniedException` (thrown inside a controller) | 403 | `auth.forbidden` | `"Forbidden"` | Same shape a filter-level 403 produces — a controller-level denial never falls through to the 500 catch-all. |
| `AuthenticationException` (thrown inside a controller) | 401 | `auth.unauthorized` | `"Unauthorized"` | |
| `ErrorResponseException` | keeps `ex.statusCode` | `request.rejected` | `ex.body.detail` or `"Request failed"` | Generic pass-through for Spring's own status-carrying exceptions. |
| Anything else (`Exception`) | 500 | `internal` | `"An unexpected error occurred."` (fixed string) | Full exception logged server-side at `ERROR`; **nothing** from it — not the message, class, or stack — reaches the client. |

### Example: a domain exception from `platform-core` renders correctly with zero coupling

```kotlin
@GetMapping("/things")
fun list(@RequestParam cursor: String): Things =
    CursorCodec(signingKey).decode(Cursor(cursor)).let { /* ... */ }
```

A tampered `cursor` throws `platform-core`'s `InvalidCursorException` (a
`PlatformException`, `code = "paging.invalid_cursor"`, status `400`) — `FrameworkExceptionHandler`
renders it correctly without ever importing anything from `paging`.

## Jackson defaults

`platform-web` auto-configures a `Jackson2ObjectMapperBuilderCustomizer`:

- `null`-valued fields are omitted from output (`NON_NULL`).
- Dates/times serialize as ISO-8601 strings, not epoch-millis arrays.
- **Tolerant reader**: `FAIL_ON_UNKNOWN_PROPERTIES` is disabled — an unrecognized JSON
  property in a request body does not fail deserialization.

Override this bean (name `platformJacksonCustomizer`) if you need different behavior;
it's name-scoped so other, unrelated `Jackson2ObjectMapperBuilderCustomizer` beans
coexist with it fine.

## Behaviour under failure

- A 500 never leaks an internal detail — the client sees only the fixed string
  `"An unexpected error occurred."` regardless of what the underlying exception said.
- Building your own test `ObjectMapper` to assert against these bodies? Register
  `jackson-datatype-jsr310` explicitly (`.registerKotlinModule()` +
  `.registerModule(JavaTimeModule())`) — a bare `ObjectMapper()` makes
  `ExceptionHandlerExceptionResolver` fail to *write* the `timestamp` property, catch
  that failure silently, and rethrow the **original** exception, which looks exactly
  like "the advice never matched" rather than a serialization gap.

## Testing it

```kotlin
mockMvc.perform(get("/test/platform-exception"))
    .andExpect(status().isNotFound)
    .andExpect(jsonPath("$.code").value("test.thing.not_found"))
```

Use `MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(FrameworkExceptionHandler(problems))`
with an explicitly-built `ObjectMapper` (see above) as your message converter.

## Gotchas

- A missing **primitive** Kotlin constructor parameter (`Int`, `Long`, `Boolean`, ...)
  does **not** trigger the `HttpMessageNotReadableException`/`MismatchedInputException`
  path — jackson-module-kotlin has no Jackson-observable "absent" state for a primitive,
  so it silently deserializes to `0`. Use a reference type (`String`, a boxed wrapper,
  another object) if you need the missing-field detection to fire.
- A field declared **nullable** with `@field:NotNull` and omitted from the JSON body is
  caught by Jakarta Validation (`onValidation`, 400/`request.invalid`), not by the
  malformed-body handler — only a non-null Kotlin **reference type** missing entirely
  triggers `request.malformed`.
