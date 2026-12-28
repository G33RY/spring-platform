package hu.gergoimre.platform.web.error

import hu.gergoimre.platform.core.error.PlatformException
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.web.ErrorResponse
import org.springframework.web.ErrorResponseException
import org.springframework.web.HttpMediaTypeNotAcceptableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingRequestHeaderException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import org.springframework.web.servlet.NoHandlerFoundException
import org.springframework.web.servlet.resource.NoResourceFoundException
import tools.jackson.databind.exc.MismatchedInputException
import java.util.Locale

/**
 * Genuinely cross-cutting only. Three tiers, none of which name a domain error:
 *
 * 1. **HTTP-level**: validation violations, an unreadable request body (including the
 *    Kotlin missing-required-field case, which Jackson surfaces as a [MismatchedInputException]
 *    the same as any other type mismatch — see [onMalformed]), every Spring
 *    [ErrorResponse] (unknown route, wrong method or media type, missing parameter)
 *    with its own status, and 401/403 rendered directly so a security denial never
 *    falls through to the catch-all as a 500.
 * 2. **Generic render**: [PlatformException] — renders any module's error without ever
 *    learning its name.
 * 3. **Catch-all**: an unhandled [Exception] becomes a 500 with no leaked detail.
 */
@RestControllerAdvice
class FrameworkExceptionHandler(
    private val problems: Problems,
) {
    /** Tier 2: renders ANY module's error. Never mentions one. */
    @ExceptionHandler(PlatformException::class)
    fun onPlatform(
        ex: PlatformException,
        locale: Locale,
    ): ProblemDetail {
        val body = problems.of(ex.errorType, locale, ex.message, ex.properties)
        log.info("Handled {}", ex.errorType.code)
        return body
    }

    /**
     * Tier 1: HTTP-level, not domain-level. A value that could not even be converted to
     * its field's type (a binding failure, e.g. `abc` for a `UUID` in a
     * `@ModelAttribute`) gets [BINDING_FAILURE_MESSAGE] instead of Spring's own text,
     * which names Java types and repeats the input.
     */
    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun onValidation(
        ex: MethodArgumentNotValidException,
        locale: Locale,
    ): ProblemDetail {
        val violations =
            ex.bindingResult.fieldErrors.map {
                val message = if (it.isBindingFailure) BINDING_FAILURE_MESSAGE else it.defaultMessage
                mapOf("field" to it.field, "message" to message)
            }
        return problems.of(FrameworkError.INVALID, locale, properties = mapOf("violations" to violations))
    }

    /**
     * A body that is not JSON at all, or is JSON but has the wrong shape for a field
     * (a string where a number belongs — and, for a Kotlin request DTO, a required
     * non-null field missing entirely, which jackson-module-kotlin surfaces the same
     * way). A body that is well-formed JSON but missing a field that is declared
     * *nullable* with `@NotNull` (the documented request-DTO pattern) never reaches
     * here — Jakarta validation reports it above, with the field named.
     */
    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun onMalformed(
        ex: HttpMessageNotReadableException,
        locale: Locale,
    ): ProblemDetail {
        val field =
            (ex.cause as? MismatchedInputException)?.let {
                it.path.joinToString(".") { ref -> ref.propertyName ?: "[${ref.index}]" }
            }
        return problems.of(FrameworkError.MALFORMED, locale, properties = field?.let { mapOf("field" to it) }.orEmpty())
    }

    /**
     * Security denials raised INSIDE the controller call — an annotation denial from
     * platform-security, a policy re-check — would otherwise hit the catch-all and
     * become a 500. Rendered here with the same [Problems] shape a filter-level denial
     * produces, so a 403 looks identical either way. No rethrow: a rethrown exception
     * also works, but Spring logs a WARN for every single 401/403 that way.
     */
    @ExceptionHandler(AccessDeniedException::class)
    fun onDenied(locale: Locale): ProblemDetail = problems.of(FrameworkError.FORBIDDEN, locale)

    @ExceptionHandler(AuthenticationException::class)
    fun onUnauthenticated(locale: Locale): ProblemDetail = problems.of(FrameworkError.UNAUTHORIZED, locale)

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun onUploadTooLarge(locale: Locale): ProblemDetail = problems.of(FrameworkError.PAYLOAD_TOO_LARGE, locale)

    @ExceptionHandler(MultipartException::class)
    fun onMalformedMultipart(locale: Locale): ProblemDetail = problems.of(FrameworkError.MALFORMED_MULTIPART, locale)

    /** A path variable or request parameter that doesn't convert to its declared type, e.g. `abc` for a `UUID`. */
    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun onArgumentTypeMismatch(
        ex: MethodArgumentTypeMismatchException,
        locale: Locale,
    ): ProblemDetail = problems.of(FrameworkError.INVALID_PARAMETER, locale, properties = mapOf("parameter" to ex.name))

    /** Spring's own status-carrying exceptions keep their status. */
    @ExceptionHandler(ErrorResponseException::class)
    fun onErrorResponse(
        ex: ErrorResponseException,
        locale: Locale,
    ): ResponseEntity<ProblemDetail> = renderErrorResponse(ex, locale)

    /**
     * Tier 3: catch-all. The client gets a trace id and nothing else — never the
     * message, class name, or stack frame.
     *
     * Spring MVC's request errors (an unknown route, a wrong method or media type, a
     * missing parameter) implement [ErrorResponse] without extending
     * [ErrorResponseException], so they arrive here and keep their own status instead.
     */
    @ExceptionHandler(Exception::class)
    fun onUnexpected(
        ex: Exception,
        locale: Locale,
    ): ResponseEntity<ProblemDetail> {
        if (ex is ErrorResponse) return renderErrorResponse(ex, locale)
        log.error("Unhandled exception", ex)
        return ResponseEntity.internalServerError().body(problems.of(FrameworkError.INTERNAL, locale))
    }

    /**
     * Keeps the exception's status and headers (`Allow` on a 405, `Accept` on a 415) and
     * names the case with a [FrameworkError]. A status-carrying exception with no more
     * specific code is `request.rejected`; a 5xx one never shows its detail.
     */
    private fun renderErrorResponse(
        ex: ErrorResponse,
        locale: Locale,
    ): ResponseEntity<ProblemDetail> {
        fun problem(
            type: FrameworkError,
            property: Pair<String, Any?>? = null,
        ) = problems.of(type, locale, properties = listOfNotNull(property).toMap())

        val body =
            when (ex) {
                is NoResourceFoundException, is NoHandlerFoundException -> {
                    problem(FrameworkError.NOT_FOUND)
                }

                is HttpRequestMethodNotSupportedException -> {
                    problem(FrameworkError.METHOD_NOT_ALLOWED, "method" to ex.method)
                }

                is HttpMediaTypeNotAcceptableException -> {
                    problem(FrameworkError.NOT_ACCEPTABLE)
                }

                is HttpMediaTypeNotSupportedException -> {
                    problem(FrameworkError.UNSUPPORTED_MEDIA_TYPE, "contentType" to ex.contentType?.toString())
                }

                is MissingServletRequestParameterException -> {
                    problem(FrameworkError.MISSING_PARAMETER, "parameter" to ex.parameterName)
                }

                is MissingServletRequestPartException -> {
                    problem(FrameworkError.MISSING_PARAMETER, "parameter" to ex.requestPartName)
                }

                is MissingRequestHeaderException -> {
                    problem(FrameworkError.MISSING_HEADER, "header" to ex.headerName)
                }

                else -> {
                    rejected(ex, locale)
                }
            }
        return ResponseEntity.status(body.status).headers(ex.headers).body(body)
    }

    private fun rejected(
        ex: ErrorResponse,
        locale: Locale,
    ): ProblemDetail {
        val serverError = ex.statusCode.is5xxServerError
        if (serverError) log.error("Request failed with a server-error status", ex as Throwable)
        val detail = ex.body.detail?.takeUnless { serverError } ?: FrameworkError.REJECTED.message
        return problems.of(FrameworkError.REJECTED, locale, detail = detail, status = ex.statusCode)
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger(FrameworkExceptionHandler::class.java)
        const val BINDING_FAILURE_MESSAGE = "Value has the wrong type or format"
    }
}
