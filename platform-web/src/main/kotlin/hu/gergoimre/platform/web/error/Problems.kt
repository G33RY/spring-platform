package hu.gergoimre.platform.web.error

import hu.gergoimre.platform.core.error.ErrorType
import io.micrometer.tracing.Tracer
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ProblemDetail
import java.time.Clock
import java.time.Instant
import java.util.Locale

/**
 * The one place that decides the RFC 9457 (Problem Details for HTTP APIs) wire shape.
 * Every error response in a spring-platform application — from [FrameworkExceptionHandler]
 * or a module's own `@RestControllerAdvice` — goes through this class, so the shape
 * (`code`, `traceId`, `timestamp`) never drifts between endpoints.
 *
 * A problem built from an [ErrorType] gets its `detail` from [localizer] when it has a
 * translation for the request's locale.
 */
class Problems(
    private val clock: Clock,
    private val tracerProvider: ObjectProvider<Tracer>,
    private val localizer: ProblemDetailLocalizer = ProblemDetailLocalizer.DEFAULT,
) {
    /**
     * Builds the problem for [type]: its status and code, the [localizer]'s `detail` for
     * [locale] (falling back to [detail]), and every [properties] entry as a top-level
     * member except the [RESERVED_PROPERTY_KEYS], which are dropped rather than allowed
     * to overwrite the framework-owned values. [status] defaults to the type's own;
     * only a pass-through of a status-carrying exception overrides it.
     */
    fun of(
        type: ErrorType,
        locale: Locale,
        detail: String = type.message,
        properties: Map<String, Any?> = emptyMap(),
        status: HttpStatusCode = HttpStatusCode.valueOf(type.status),
    ): ProblemDetail =
        build(status, localizer.localize(type, properties, locale) ?: detail, type.code) {
            properties.forEach { (key, value) ->
                if (key !in RESERVED_PROPERTY_KEYS) setProperty(key, value)
            }
        }

    /**
     * Builds a [ProblemDetail] for [status] with the given [detail] message and stable
     * machine [code]. [extra] adds any error-specific properties. The [localizer] is not
     * consulted, because there is no [ErrorType] to translate; prefer the [ErrorType]
     * overload for anything a client reads.
     */
    fun of(
        status: HttpStatus,
        detail: String,
        code: String,
        extra: ProblemDetail.() -> Unit = {},
    ): ProblemDetail = build(status, detail, code, extra)

    private fun build(
        status: HttpStatusCode,
        detail: String,
        code: String,
        extra: ProblemDetail.() -> Unit,
    ): ProblemDetail =
        ProblemDetail.forStatusAndDetail(status, detail).apply {
            setProperty("code", code)
            setProperty("traceId", currentTraceId())
            setProperty("timestamp", Instant.now(clock))
            extra()
        }

    private fun currentTraceId(): String? =
        tracerProvider.ifAvailable
            ?.currentSpan()
            ?.context()
            ?.traceId()

    companion object {
        /**
         * Property keys every problem sets itself. A property using one of these is dropped
         * by the [ErrorType] overload of [of] rather than silently overwriting the
         * framework-owned value (e.g. a details map keyed "code" clobbering the stable
         * [ErrorType.code]).
         */
        val RESERVED_PROPERTY_KEYS = setOf("code", "traceId", "timestamp")
    }
}
