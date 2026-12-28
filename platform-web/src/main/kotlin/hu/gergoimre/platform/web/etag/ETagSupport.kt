package hu.gergoimre.platform.web.etag

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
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
    PRECONDITION_REQUIRED(
        "web.etag.if_match_required",
        HttpStatus.PRECONDITION_REQUIRED.value(),
        "This request must include an If-Match header with the resource's current ETag",
    ),
}

/**
 * Thrown by [ETagSupport.requireIfMatch] when the request's `If-Match` header does not
 * match the resource's current version — rendered as `409` by
 * [hu.gergoimre.platform.web.error.FrameworkExceptionHandler]'s generic [PlatformException] tier.
 */
class ETagMismatchException(
    expectedETag: String,
    providedIfMatch: String?,
) : PlatformException(
        ETagError.VERSION_MISMATCH,
        properties = mapOf("expectedETag" to expectedETag, "providedIfMatch" to providedIfMatch),
    )

/**
 * Thrown by [ETagSupport.requireIfMatch] with `required = true` when the request has no
 * `If-Match` header — rendered as `428 Precondition Required` (RFC 6585).
 */
class ETagRequiredException(
    expectedETag: String,
) : PlatformException(ETagError.PRECONDITION_REQUIRED, properties = mapOf("expectedETag" to expectedETag))

/**
 * A small helper for optimistic locking via `ETag`/`If-Match`: a caller reads a
 * resource's version, sends it back as `If-Match` on the next write, and
 * [requireIfMatch] throws [ETagMismatchException] if the resource moved on since.
 */
object ETagSupport {
    /** A strong ETag for [version] — any value with a stable `toString()`, e.g. a row version number. */
    fun toETag(version: Any): String = "\"$version\""

    /**
     * Compares [request]'s `If-Match` header against [currentVersion]. `If-Match: *`
     * always passes. A missing header throws [ETagRequiredException] when [required] is
     * true (a write that must always be conditional); otherwise the write is treated as
     * unconditional and not checked.
     */
    @JvmOverloads
    fun requireIfMatch(
        request: HttpServletRequest,
        currentVersion: Any,
        required: Boolean = false,
    ) {
        val expected = toETag(currentVersion)
        val ifMatch = request.getHeader(HttpHeaders.IF_MATCH)
        if (ifMatch == null) {
            if (required) throw ETagRequiredException(expected)
            return
        }
        if (ifMatch != expected && ifMatch != "*") {
            throw ETagMismatchException(expected, ifMatch)
        }
    }
}
