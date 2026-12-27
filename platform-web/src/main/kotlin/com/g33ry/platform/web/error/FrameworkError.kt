package com.g33ry.platform.web.error

import com.g33ry.platform.core.error.ErrorType

/**
 * The codes the framework itself renders: HTTP-level request errors, the 401/403 pair
 * and the 500 catch-all. As [ErrorType]s they go through the same
 * [ProblemDetailLocalizer] as a module's own errors. [message] is the English `detail`.
 */
enum class FrameworkError(
    override val code: String,
    override val status: Int,
    override val message: String,
) : ErrorType {
    INVALID("request.invalid", 400, "Request validation failed"),
    MALFORMED("request.malformed", 400, "Request body could not be read"),
    MALFORMED_MULTIPART("request.malformed_multipart", 400, "Multipart request could not be read"),
    PAYLOAD_TOO_LARGE("request.payload_too_large", 413, "Upload exceeds the maximum allowed size"),

    /** A Spring status-carrying exception with no more specific code; rendered with that exception's status. */
    REJECTED("request.rejected", 400, "Request failed"),
    UNAUTHORIZED("auth.unauthorized", 401, "Unauthorized"),
    FORBIDDEN("auth.forbidden", 403, "Forbidden"),
    INTERNAL("internal", 500, "An unexpected error occurred."),
}
