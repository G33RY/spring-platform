package hu.gergoimre.platform.security.error

import hu.gergoimre.platform.core.error.ErrorType

/** The problems platform-security's API chain writes besides 401/403. [message] is the English `detail`. */
enum class SecurityError(
    override val code: String,
    override val status: Int,
    override val message: String,
) : ErrorType {
    /** A cross-origin request from an origin not in `platform.security.cors.allowed-origins`. */
    CORS_REJECTED("request.cors_rejected", 403, "Cross-origin requests from this origin are not allowed"),

    /** A state-changing browser request from another site, rejected by the same-origin check. */
    CROSS_SITE_REJECTED("request.cross_site_rejected", 403, "Cross-site requests are not allowed"),
}
