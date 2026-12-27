package com.g33ry.platform.security.error

import com.g33ry.platform.core.error.ErrorType

/** The problems platform-security's API chain writes besides 401/403. [message] is the English `detail`. */
enum class SecurityError(
    override val code: String,
    override val status: Int,
    override val message: String,
) : ErrorType {
    /** A cross-origin request from an origin not in `platform.security.cors.allowed-origins`. */
    CORS_REJECTED("request.cors_rejected", 403, "Cross-origin requests from this origin are not allowed"),
}
