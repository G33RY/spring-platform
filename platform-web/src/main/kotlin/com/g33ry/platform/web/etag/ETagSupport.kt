package com.g33ry.platform.web.etag

import com.g33ry.platform.core.error.ErrorType
import com.g33ry.platform.core.error.PlatformException
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus

enum class ETagError(
    override val code: String,
    override val status: Int,
    override val message: String,
) : ErrorType {
    VERSION_MISMATCH(
        "web.etag.version_mismatch",
        HttpStatus.CONFLICT.value(),
        "The resource has been modified since it was last read",
    ),
}

/**
 * Thrown by [ETagSupport.requireIfMatch] when the request's `If-Match` header does not
 * match the resource's current version — rendered as `409` by
 * [com.g33ry.platform.web.error.FrameworkExceptionHandler]'s generic [PlatformException] tier.
 */
class ETagMismatchException(
    expectedETag: String,
    providedIfMatch: String?,
) : PlatformException(
        ETagError.VERSION_MISMATCH,
        properties = mapOf("expectedETag" to expectedETag, "providedIfMatch" to providedIfMatch),
    )

/**
 * A small helper for optimistic locking via `ETag`/`If-Match`: a caller reads a
 * resource's version, sends it back as `If-Match` on the next write, and
 * [requireIfMatch] throws [ETagMismatchException] if the resource moved on since.
 */
object ETagSupport {
    /** A strong ETag for [version] — any value with a stable `toString()`, e.g. a row version number. */
    fun toETag(version: Any): String = "\"$version\""

    /**
     * Compares [request]'s `If-Match` header against [currentVersion]. A missing header
     * is treated as unconditional (no check) — enforce its presence separately if a
     * write must always be conditional. `If-Match: *` always passes.
     */
    fun requireIfMatch(
        request: HttpServletRequest,
        currentVersion: Any,
    ) {
        val ifMatch = request.getHeader(HttpHeaders.IF_MATCH) ?: return
        val expected = toETag(currentVersion)
        if (ifMatch != expected && ifMatch != "*") {
            throw ETagMismatchException(expected, ifMatch)
        }
    }
}
