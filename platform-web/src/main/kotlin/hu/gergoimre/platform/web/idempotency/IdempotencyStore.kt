package hu.gergoimre.platform.web.idempotency

import java.time.Duration
import java.time.Instant

/** Identifies one idempotency-key "slot": a specific caller, at a specific endpoint, using a specific key. */
data class IdempotencyScope(
    val key: String,
    val principalSubject: String,
    val endpoint: String,
)

/**
 * A previously completed response, replayed verbatim on a matching retry.
 *
 * [headers] holds every end-to-end response header (e.g. `Location`, `ETag`) as
 * name → values. Hop-by-hop and connection-specific headers are never captured.
 */
class StoredResponse(
    val statusCode: Int,
    val contentType: String?,
    val body: ByteArray,
    val headers: Map<String, List<String>> = emptyMap(),
) {
    override fun equals(other: Any?): Boolean =
        other is StoredResponse &&
            statusCode == other.statusCode &&
            contentType == other.contentType &&
            body.contentEquals(other.body) &&
            headers == other.headers

    override fun hashCode(): Int {
        var result = statusCode
        result = HASH_PRIME * result + (contentType?.hashCode() ?: 0)
        result = HASH_PRIME * result + body.contentHashCode()
        result = HASH_PRIME * result + headers.hashCode()
        return result
    }

    private companion object {
        const val HASH_PRIME = 31
    }
}

/** The outcome of [IdempotencyStore.begin] — see each case for what the caller must do. */
sealed interface IdempotencyBeginResult {
    /**
     * Nobody else holds this scope right now. The caller must process the request and
     * then call [IdempotencyStore.complete] or [IdempotencyStore.release].
     */
    data object Began : IdempotencyBeginResult

    /** Another request with the same scope is currently being processed. */
    data object InProgress : IdempotencyBeginResult

    /**
     * The scope already completed. If [requestHash] does not match the current
     * request's hash, this is a payload mismatch.
     */
    data class Completed(
        val requestHash: String,
        val response: StoredResponse,
    ) : IdempotencyBeginResult
}

/**
 * Storage seam for [IdempotencyKeyFilter] (IETF draft-ietf-httpapi-idempotency-key-header
 * semantics). [JdbcIdempotencyStore] is the provided implementation; implement this
 * directly for a different backing store.
 */
interface IdempotencyStore {
    /**
     * Atomically claims [scope] for processing — insert-first against a unique
     * constraint, so only one concurrent caller ever receives [IdempotencyBeginResult.Began]
     * for a given scope.
     */
    fun begin(
        scope: IdempotencyScope,
        requestHash: String,
        now: Instant,
        ttl: Duration,
    ): IdempotencyBeginResult

    /** Records the successful [response] for [scope], so a retry with the same key and payload replays it. */
    fun complete(
        scope: IdempotencyScope,
        response: StoredResponse,
        now: Instant,
    )

    /**
     * Releases [scope] without recording a response, so a retry with the same key may
     * proceed as if it were the first attempt. Used after a failed or erroring attempt,
     * so a transient failure does not permanently poison the key.
     */
    fun release(scope: IdempotencyScope)
}
