package com.g33ry.platform.web.error

import com.g33ry.platform.core.error.PlatformException
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.AuthenticationException
import org.springframework.web.ErrorResponseException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import tools.jackson.databind.exc.MismatchedInputException

/**
 * Genuinely cross-cutting only. Three tiers, none of which name a domain error:
 *
 * 1. **HTTP-level**: validation violations, an unreadable request body (including the
 *    Kotlin missing-required-field case, which Jackson surfaces as a [MismatchedInputException]
 *    the same as any other type mismatch — see [onMalformed]), Spring's own
 *    status-carrying [ErrorResponseException], and 401/403 rendered directly so a
 *    security denial never falls through to the catch-all as a 500.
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
    fun onPlatform(ex: PlatformException): ProblemDetail {
        val body =
            problems.of(HttpStatus.valueOf(ex.errorType.status), ex.message, ex.errorType.code) {
                ex.properties.forEach { (key, value) ->
                    if (key !in Problems.RESERVED_PROPERTY_KEYS) setProperty(key, value)
                }
            }
        log.info("Handled {}", ex.errorType.code)
        return body
    }

    /** Tier 1: HTTP-level, not domain-level. */
    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun onValidation(ex: MethodArgumentNotValidException): ProblemDetail =
        problems.of(HttpStatus.BAD_REQUEST, "Request validation failed", "request.invalid") {
            setProperty(
                "violations",
                ex.bindingResult.fieldErrors.map { mapOf("field" to it.field, "message" to it.defaultMessage) },
            )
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
    fun onMalformed(ex: HttpMessageNotReadableException): ProblemDetail =
        problems.of(HttpStatus.BAD_REQUEST, "Request body could not be read", "request.malformed") {
            (ex.cause as? MismatchedInputException)?.let {
                setProperty("field", it.path.joinToString(".") { ref -> ref.propertyName ?: "[${ref.index}]" })
            }
        }

    /**
     * Security denials raised INSIDE the controller call — an annotation denial from
     * platform-security, a policy re-check — would otherwise hit the catch-all and
     * become a 500. Rendered here with the same [Problems] shape a filter-level denial
     * produces, so a 403 looks identical either way. No rethrow: a rethrown exception
     * also works, but Spring logs a WARN for every single 401/403 that way.
     */
    @ExceptionHandler(AccessDeniedException::class)
    fun onDenied(): ProblemDetail = problems.of(HttpStatus.FORBIDDEN, "Forbidden", "auth.forbidden")

    @ExceptionHandler(AuthenticationException::class)
    fun onUnauthenticated(): ProblemDetail = problems.of(HttpStatus.UNAUTHORIZED, "Unauthorized", "auth.unauthorized")

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun onUploadTooLarge(): ProblemDetail =
        problems.of(
            HttpStatus.CONTENT_TOO_LARGE,
            "Upload exceeds the maximum allowed size",
            "request.payload_too_large",
        )

    @ExceptionHandler(MultipartException::class)
    fun onMalformedMultipart(): ProblemDetail =
        problems.of(HttpStatus.BAD_REQUEST, "Multipart request could not be read", "request.malformed_multipart")

    /** Spring's own status-carrying exceptions keep their status. */
    @ExceptionHandler(ErrorResponseException::class)
    fun onErrorResponse(ex: ErrorResponseException): ProblemDetail =
        problems.of(HttpStatus.valueOf(ex.statusCode.value()), ex.body.detail ?: "Request failed", "request.rejected")

    /**
     * Tier 3: catch-all. The client gets a trace id and nothing else — never the
     * message, class name, or stack frame.
     */
    @ExceptionHandler(Exception::class)
    fun onUnexpected(ex: Exception): ProblemDetail {
        log.error("Unhandled exception", ex)
        return problems.of(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.", "internal")
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger(FrameworkExceptionHandler::class.java)
    }
}
