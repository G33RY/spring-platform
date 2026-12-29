# Error responses

Module: `platform-web` (`hu.gergoimre.platform.web.error`).

Every response `FrameworkExceptionHandler` and the filters write, with its status,
`code`, `detail` and extra members. To throw your own errors and localize them, see
[Return errors as problem details](../guides/errors-and-problems.md).

For a real response, status line and JSON body, see
[What the client receives](../guides/errors-and-problems.md#what-the-client-receives).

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

## Problems written before Spring MVC

A filter or a Spring Security handler has no message converter to write a
`ProblemDetail` for it. Those writers (the `Idempotency-Key` filter, the 401 entry
point, the 403 handler) build the body with `Problems` and write it with
`ProblemResponses.write(response, problem, objectMapper)`.

That sets the status, and `Content-Type: application/problem+json;charset=UTF-8`, so a
non-ASCII `detail` reaches the client intact.

> [!TIP]
> Use `ProblemResponses.write` in your own filters too; without an explicit encoding the
> servlet container writes ISO-8859-1.

## Next steps

- [Return errors as problem details](../guides/errors-and-problems.md): throw a domain
  error and localize `detail`.
- [Troubleshooting](../troubleshooting.md): look up an exact error message.
- [Configuration reference](configuration.md): every property that changes these
  responses.
