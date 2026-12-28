package hu.gergoimre.platform.web.error

import hu.gergoimre.platform.core.error.ErrorType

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
    NOT_FOUND("request.not_found", 404, "No endpoint matches this request"),
    METHOD_NOT_ALLOWED("request.method_not_allowed", 405, "This endpoint does not support the request method"),
    NOT_ACCEPTABLE("request.not_acceptable", 406, "No representation matches the Accept header"),
    UNSUPPORTED_MEDIA_TYPE(
        "request.unsupported_media_type",
        415,
        "This endpoint does not accept the request's content type",
    ),
    MISSING_PARAMETER("request.missing_parameter", 400, "A required request parameter is missing"),
    MISSING_HEADER("request.missing_header", 400, "A required request header is missing"),
    INVALID_PARAMETER("request.invalid_parameter", 400, "A request parameter has an invalid value"),

    /** A Spring status-carrying exception with no more specific code; rendered with that exception's status. */
    REJECTED("request.rejected", 400, "Request failed"),
    UNAUTHORIZED("auth.unauthorized", 401, "Unauthorized"),
    FORBIDDEN("auth.forbidden", 403, "Forbidden"),
    INTERNAL("internal", 500, "An unexpected error occurred."),
}
