# Return errors as problem details

Modules: `platform-core` (`ErrorType`, `PlatformException`), `platform-web` (`Problems`,
`ProblemDetailLocalizer`, `FrameworkExceptionHandler`, Jackson defaults).

Without a shared shape, every project invents its own JSON error envelope and every
client special-cases it. spring-platform renders **every** error, from a typo'd request
body to an unhandled crash, as one [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457)
`ProblemDetail`.

On this page you'll declare an error catalogue, throw a domain error, see what the
client receives, and localize `detail`. Every status the framework itself produces is
listed in the [error responses reference](../reference/error-responses.md).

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
on.

`INVALID_AMOUNT` overrides `message` directly on the enum constant, in a per-entry class
body, when the derived sentence isn't good enough. Both are thrown the same way:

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

> [!CAUTION]
> **`properties` goes to the wire verbatim.** Before adding one, ask: would I be happy
> to see this map in a screenshot on a public forum? Never put internal state or another
> user's data in it.

Avoid the framework-owned keys `code`, `traceId`, and `timestamp`. `Problems` sets those
itself and drops any `properties` entry that reuses one, so a `properties` map keyed
`"code"` (e.g. `mapOf("code" to rawInput)`) never overwrites the stable
`ErrorType.code`; it is silently omitted instead. Pick a more specific key for that kind
of value (`CurrencyCode.of`'s `UNKNOWN_CURRENCY` carries the rejected input as
`invalidCurrency`, not `code`).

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
`OrdersController`, captured byte-for-byte by `OrdersControllerTest`'s
`looking up an unknown order returns a not-found domain error`.

- `code` and `timestamp` (from the injected `Clock`) are always present.
- `traceId` is present only when a `Tracer` bean reports a current span (Jackson's
  `NON_NULL` inclusion drops it otherwise).
- The standard RFC 9457 `type`/`title`/`status` members that
  `ProblemDetail.forStatusAndDetail` emits are always present.
- Every entry in `properties` is copied onto the body directly (`"orderId"` above).
- `detail` is `ErrorType.message`, which defaults to a title-cased rendering of the
  code's last segment (`orders.not_found` → `Not found`).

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
- every `FrameworkError` in the
  [error responses reference](../reference/error-responses.md) (`request.malformed`
  passes its `field`);
- the problems the `Idempotency-Key` filter writes (`IdempotencyError`);
- platform-security's 401/403 handlers.

It returns `null` to keep the English text; the default bean always does. In
`FrameworkExceptionHandler` the locale comes from Spring MVC's `LocaleResolver`
(`Accept-Language` unless you configured another). A filter has no `LocaleResolver`
yet, so the filter-written problems use the servlet request's own `Accept-Language`
locale.

A `Problems.of(status, detail, code)` call has no `ErrorType` and is never localized;
build a problem from an `ErrorType` for anything a person reads.

## A library exception renders correctly with zero coupling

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
  Every other status is in the [error responses reference](../reference/error-responses.md).

> [!WARNING]
> Building your own test `JsonMapper` to assert against these bodies? Register the
> Kotlin module explicitly (`JsonMapper.builder().addModule(KotlinModule.Builder().build())`).
> A bare `JsonMapper()` makes `ExceptionHandlerExceptionResolver` fail to *write* the
> response body, catch that failure silently, and rethrow the **original** exception,
> which looks exactly like "the advice never matched" rather than a serialization gap.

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

## Next steps

- [Error responses](../reference/error-responses.md): every status, `code` and `detail`
  the framework produces.
- [Page through results](pagination.md): a library exception (`InvalidCursorException`)
  rendered with no special case.
- [Test your application](../testing.md): assert on problem bodies in tests.
