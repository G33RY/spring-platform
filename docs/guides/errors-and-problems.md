# Errors and Problems

Modules: `platform-core` (`ErrorType`, `PlatformException`), `platform-web` (`Problems`,
`ProblemDetailLocalizer`, `FrameworkExceptionHandler`, Jackson defaults).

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

`examples/single-tenant`'s `OrdersController` declares its own error catalogue and
throws both shapes — a default-derived message, and an overridden one:

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersController.kt#L57-L66 -->
```kotlin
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
```

(`HTTP_NOT_FOUND`/`HTTP_UNPROCESSABLE_ENTITY` are private `404`/`422` constants declared
just above this enum — detekt's `MagicNumber` rule applies to example code too.)

You don't have to supply a message — `ErrorType.message` derives one from the code's
last dot-segment: `"orders.not_found"` → `"Not found"` (underscores become spaces, only
the first character is capitalized), which is exactly what `OrderError.NOT_FOUND` relies
on. `INVALID_AMOUNT` overrides `message` directly on the enum constant, in a per-entry
class body, when the derived sentence isn't good enough. Both are thrown the same way:

<!-- include: examples/single-tenant/src/main/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersController.kt#L43-L51 -->
```kotlin
    @GetMapping("/orders/{id}")
    @HasAuthority("app:orders:charge")
    fun get(
        @PathVariable id: String,
    ): ChargeResponse {
        val charge = charges[id]
        if (charge != null) return charge
        throw PlatformException(OrderError.NOT_FOUND, properties = mapOf("orderId" to id))
    }
```

Only declare a subclass of `PlatformException` when a payload shape recurs at multiple
throw sites (see `InvalidCursorException`, `ETagMismatchException` in the platform
itself). A one-off error just throws `PlatformException(SomeError.CODE)` directly, as
`OrderError.INVALID_AMOUNT` does in `OrdersController.charge`.

**`properties` goes to the wire verbatim.** Before adding one, ask: would I be happy to
see this map in a screenshot on a public forum? Never put internal state or another
user's data in it. Avoid the framework-owned keys `code`, `traceId`, and `timestamp` —
`Problems` sets those itself and drops any `properties` entry that
reuses one, so a `properties` map keyed `"code"` (e.g. `mapOf("code" to rawInput)`)
never overwrites the stable `ErrorType.code`; it is silently omitted instead. Pick a
more specific key for that kind of value (`CurrencyCode.of`'s `UNKNOWN_CURRENCY`
carries the rejected input as `invalidCurrency`, not `code`).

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
  "code": "orders.not_found",
  "timestamp": "2026-08-28T12:00:00Z",
  "orderId": "does-not-exist"
}
```

This is `GET /api/v1/orders/does-not-exist` against `examples/single-tenant`'s
`OrdersController` (below), captured byte-for-byte by
`OrdersControllerTest`'s `looking up an unknown order returns a not-found domain error`.
`code` and `timestamp` (from the injected `Clock`) are always present, and `traceId` is
present only when a `Tracer` bean reports a current span (Jackson's `NON_NULL` inclusion
drops it otherwise). The standard RFC 9457 `type`/`title`/`status` members that
`ProblemDetail.forStatusAndDetail` emits are always present; every entry in `properties`
is copied onto the body directly (`"orderId"` above). `detail` is `ErrorType.message`,
which defaults to a title-cased rendering of the code's last segment
(`orders.not_found` → `Not found`).

### Localizing `detail`

`code` is the stable key a client matches on; `detail` is the sentence a person reads.
To send `detail` in the caller's language, declare a `ProblemDetailLocalizer` bean:

```kotlin
@Bean
fun problemDetailLocalizer(messages: MessageSource): ProblemDetailLocalizer =
    ProblemDetailLocalizer { type, properties, locale ->
        // null when the bundle has no "problem.<code>" key: the English detail stays
        messages.getMessage("problem.${type.code}", properties.values.toTypedArray(), null, locale)
    }
```

`Problems` asks it for every problem built from an `ErrorType`:

- a thrown `PlatformException` (with its `properties`);
- every `FrameworkError` in the table below (`request.malformed` passes its `field`);
- the problems the `Idempotency-Key` filter writes (`IdempotencyError`);
- platform-security's 401/403 handlers.

It returns `null` to keep the English text; the default bean always does. In
`FrameworkExceptionHandler` the locale comes from Spring MVC's `LocaleResolver`
(`Accept-Language` unless you configured another). A filter has no `LocaleResolver`
yet, so the filter-written problems use the servlet request's own `Accept-Language`
locale. A `Problems.of(status, detail, code)` call has no `ErrorType` and is never
localized; build a problem from an `ErrorType` for anything a person reads.

## Every status `FrameworkExceptionHandler` produces

Every framework code below is a `FrameworkError` constant, and its English `detail` is
that constant's `message`.

| Exception | Status | `code` | `detail` | Notes |
| --- | --- | --- | --- | --- |
| `PlatformException` | `ex.errorType.status` | `ex.errorType.code` | `ex.message` (defaults to `errorType.message`) | Every `ex.properties` entry copied onto the body. Logged at `INFO`: `"Handled {code}"` — never the stack. |
| `MethodArgumentNotValidException` (Jakarta Validation, or a `@ModelAttribute` field that could not be converted) | 400 | `request.invalid` | `"Request validation failed"` | `violations`: `[{"field": ..., "message": ...}]`, one per failed field. A value that could not be converted to its field's type (`abc` for a `UUID`) gets the fixed message `"Value has the wrong type or format"`, never Spring's own text, which names Java types and repeats the input. |
| `HttpMessageNotReadableException` — malformed body, or a Kotlin non-null reference field missing entirely | 400 | `request.malformed` | `"Request body could not be read"` | `field` is set only when the cause is `MismatchedInputException` (the missing-Kotlin-field case) — joins the JSON path with `.`, e.g. `"name"`. Non-JSON bodies get no `field`. |
| `MaxUploadSizeExceededException` — multipart upload over `spring.servlet.multipart.*` limits | 413 | `request.payload_too_large` | `"Upload exceeds the maximum allowed size"` | |
| `MultipartException` — multipart body that cannot be parsed | 400 | `request.malformed_multipart` | `"Multipart request could not be read"` | |
| `AccessDeniedException` (thrown inside a controller) | 403 | `auth.forbidden` | `"Forbidden"` | Same shape a filter-level 403 produces — a controller-level denial never falls through to the 500 catch-all. |
| `AuthenticationException` (thrown inside a controller) | 401 | `auth.unauthorized` | `"Unauthorized"` | |
| `NoResourceFoundException`, `NoHandlerFoundException` (unknown route) | 404 | `request.not_found` | `"No endpoint matches this request"` | |
| `HttpRequestMethodNotSupportedException` | 405 | `request.method_not_allowed` | `"This endpoint does not support the request method"` | `method`; the `Allow` response header lists the supported ones. |
| `HttpMediaTypeNotAcceptableException` | 406 | `request.not_acceptable` | `"No representation matches the Accept header"` | |
| `HttpMediaTypeNotSupportedException` | 415 | `request.unsupported_media_type` | `"This endpoint does not accept the request's content type"` | `contentType`; the `Accept` response header lists the supported ones. |
| `MissingServletRequestParameterException`, `MissingServletRequestPartException` | 400 | `request.missing_parameter` | `"A required request parameter is missing"` | `parameter`. |
| `MissingRequestHeaderException` | 400 | `request.missing_header` | `"A required request header is missing"` | `header`. |
| `MethodArgumentTypeMismatchException` (e.g. `abc` for a `UUID` path variable) | 400 | `request.invalid_parameter` | `"A request parameter has an invalid value"` | `parameter`. |
| Any other `ErrorResponse` (`ErrorResponseException`, `ResponseStatusException`, the rest of Spring MVC's request errors) | keeps `ex.statusCode` | `request.rejected` | `ex.body.detail` for a 4xx; `"Request failed"` for a 5xx | Response headers from the exception are kept. A 5xx is logged at `ERROR` and never shows its detail. The reason of a 4xx `ResponseStatusException` is sent to the client exactly as written, so never put internal data (another user's data, SQL, ids the caller may not see) in it. |
| Anything else (`Exception`) that is not an `ErrorResponse` | 500 | `internal` | `"An unexpected error occurred."` (fixed string) | Full exception logged server-side at `ERROR`; **nothing** from it — not the message, class, or stack — reaches the client. |

### Problems written before Spring MVC

A filter or a Spring Security handler has no message converter to write a
`ProblemDetail` for it. Those writers (the `Idempotency-Key` filter, the 401 entry
point, the 403 handler) build the body with `Problems` and write it with
`ProblemResponses.write(response, problem, objectMapper)`. That sets the status, and
`Content-Type: application/problem+json;charset=UTF-8`, so a non-ASCII `detail` reaches
the client intact. Use it in your own filters too; without an explicit encoding the
servlet container writes ISO-8859-1.

### A library exception renders correctly with zero coupling

`platform-core`'s own `InvalidCursorException` (see [Pagination](pagination.md)) is a
`PlatformException` with `code = "paging.invalid_cursor"`, status `400` — thrown deep
inside `CursorCodec.decode` when a client-supplied cursor is tampered with or malformed.
`FrameworkExceptionHandler` renders it correctly with no special case: it only ever
matches on `PlatformException`, never on any specific `ErrorType`, so a domain exception
crosses from `platform-core` into `platform-web`'s rendering layer without either module
importing the other's types.

## Jackson defaults

`platform-web` auto-configures a `JsonMapperBuilderCustomizer`:

- `null`-valued fields are omitted from output (`NON_NULL`).
- Dates/times serialize as ISO-8601 strings, not epoch-millis arrays.
- **Tolerant reader**: `FAIL_ON_UNKNOWN_PROPERTIES` is disabled — an unrecognized JSON
  property in a request body does not fail deserialization.
- `Money` reads and writes as `{"amount":"10.00","currency":"EUR"}` through a separate
  bean, `platformMoneyJacksonModule` — see [Send and store Money](money-wire-and-storage.md#putting-money-on-the-wire).

Override this bean (name `platformJacksonCustomizer`) if you need different behavior;
it's name-scoped so other, unrelated `JsonMapperBuilderCustomizer` beans coexist with it
fine.

## Behaviour under failure

- A 500 never leaks an internal detail — the client sees only the fixed string
  `"An unexpected error occurred."` regardless of what the underlying exception said.
- Building your own test `JsonMapper` to assert against these bodies? Register the
  Kotlin module explicitly (`JsonMapper.builder().addModule(KotlinModule.Builder().build())`)
  — a bare `JsonMapper()` makes `ExceptionHandlerExceptionResolver` fail to *write* the
  response body, catch that failure silently, and rethrow the **original** exception,
  which looks exactly like "the advice never matched" rather than a serialization gap.

## Testing it

The library's own test of this exact rendering, from
[`FrameworkExceptionHandlerTest`](../../platform-web/src/test/kotlin/hu/gergoimre/platform/web/error/FrameworkExceptionHandlerTest.kt):

<!-- include: platform-web/src/test/kotlin/hu/gergoimre/platform/web/error/FrameworkExceptionHandlerTest.kt#L187-L196 -->
```kotlin
                    type == FrameworkError.MALFORMED -> "A kérés törzse nem olvasható (${properties["field"]})"
                    else -> null
                }
            }
        val problems = Problems(clock, tracerProvider, localizer)
        // Explicit: Jackson 3's databind has java.time support built in (no module
        // needed), but the Kotlin module's missing-required-parameter strictness still
        // matters for these tests, so build the mapper explicitly rather than relying on
        // Boot's own auto-configured one.
        //
```

Built with `MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(FrameworkExceptionHandler(problems))`
and an explicitly-built `JsonMapper` (see above) as the message converter — see the
full test class for that setup.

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
