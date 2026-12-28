package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.web.idempotency.IdempotencyBeginResult
import hu.gergoimre.platform.web.idempotency.IdempotencyScope
import hu.gergoimre.platform.web.idempotency.IdempotencyStore
import hu.gergoimre.platform.web.idempotency.StoredResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * The smallest compiling `IdempotencyStore` that satisfies the atomic-claim contract -
 * see docs/guides/overriding-beans.md. A production deployment without a relational
 * database (one already standardized on Redis, say) would swap this for a Redis-backed
 * implementation using `SETNX` for the same atomic claim - the interface contract, and
 * everything downstream of it in `IdempotencyKeyFilter`, is identical either way. Not
 * wired into this app (it keeps the JDBC-backed default so its own idempotency tests
 * exercise the real schema); this class exists to be read and unit-tested.
 */
class InMemoryIdempotencyStore : IdempotencyStore {
    private val entries = ConcurrentHashMap<IdempotencyScope, Entry>()

    override fun begin(
        scope: IdempotencyScope,
        requestHash: String,
        now: Instant,
        ttl: Duration,
    ): IdempotencyBeginResult {
        entries.computeIfPresent(scope) { _, existing -> if (existing.expiresAt <= now) null else existing }
        val claimed = entries.putIfAbsent(scope, Entry(requestHash, now.plus(ttl)))
        return when {
            claimed == null -> IdempotencyBeginResult.Began
            claimed.response == null -> IdempotencyBeginResult.InProgress
            else -> IdempotencyBeginResult.Completed(claimed.requestHash, claimed.response)
        }
    }

    override fun complete(
        scope: IdempotencyScope,
        response: StoredResponse,
        now: Instant,
    ) {
        entries.computeIfPresent(scope) { _, existing -> existing.copy(response = response) }
    }

    override fun release(scope: IdempotencyScope) {
        entries.remove(scope)
    }

    private data class Entry(
        val requestHash: String,
        val expiresAt: Instant,
        val response: StoredResponse? = null,
    )
}
