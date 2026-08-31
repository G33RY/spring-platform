package com.g33ry.platform.web.error

import io.micrometer.tracing.Tracer
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import java.time.Clock
import java.time.Instant

/**
 * The one place that decides the RFC 9457 (Problem Details for HTTP APIs) wire shape.
 * Every error response in a spring-platform application — from [FrameworkExceptionHandler]
 * or a module's own `@RestControllerAdvice` — goes through this class, so the shape
 * (`code`, `traceId`, `timestamp`) never drifts between endpoints.
 */
class Problems(
    private val clock: Clock,
    private val tracerProvider: ObjectProvider<Tracer>,
) {
    /**
     * Builds a [ProblemDetail] for [status] with the given [detail] message and stable
     * machine [code]. [extra] adds any error-specific properties (see
     * [com.g33ry.platform.core.error.PlatformException.properties]).
     */
    fun of(
        status: HttpStatus,
        detail: String,
        code: String,
        extra: ProblemDetail.() -> Unit = {},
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
         * Property keys [of] always sets itself. A [com.g33ry.platform.core.error.PlatformException.properties]
         * entry using one of these is dropped by [FrameworkExceptionHandler.onPlatform] rather than
         * silently overwriting the framework-owned value (e.g. a details map keyed "code" clobbering
         * the stable [com.g33ry.platform.core.error.ErrorType.code]).
         */
        val RESERVED_PROPERTY_KEYS = setOf("code", "traceId", "timestamp")
    }
}
