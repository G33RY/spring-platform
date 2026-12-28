package hu.gergoimre.platform.web.idempotency

import hu.gergoimre.platform.core.error.ErrorType

/** The problems [IdempotencyKeyFilter] writes. [message] is the English `detail`. */
enum class IdempotencyError(
    override val code: String,
    override val status: Int,
    override val message: String,
) : ErrorType {
    KEY_REQUIRED(
        "request.idempotency_key_required",
        400,
        "The Idempotency-Key header is required for this request",
    ),
    IN_PROGRESS(
        "request.idempotency_in_progress",
        409,
        "A request with this Idempotency-Key is already being processed",
    ),
    PAYLOAD_MISMATCH(
        "request.idempotency_payload_mismatch",
        422,
        "This Idempotency-Key was already used with a different request payload",
    ),
}
