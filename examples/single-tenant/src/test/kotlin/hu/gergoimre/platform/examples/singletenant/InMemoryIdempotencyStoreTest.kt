package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.web.idempotency.IdempotencyBeginResult
import hu.gergoimre.platform.web.idempotency.IdempotencyScope
import hu.gergoimre.platform.web.idempotency.StoredResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

/** Unit-tests InMemoryIdempotencyStore's atomic-claim contract - see docs/guides/overriding-beans.md. */
class InMemoryIdempotencyStoreTest {
    private val store = InMemoryIdempotencyStore()
    private val scope = IdempotencyScope(key = "k1", principalSubject = "demo@example.com", endpoint = "test#endpoint")
    private val now = Instant.parse("2026-08-28T12:00:00Z")

    @Test
    fun `the first caller for a scope is told it began`() {
        val result = store.begin(scope, "hash-1", now, Duration.ofHours(24))

        assertThat(result).isEqualTo(IdempotencyBeginResult.Began)
    }

    @Test
    fun `a second caller for an in-progress scope is told it is in progress`() {
        store.begin(scope, "hash-1", now, Duration.ofHours(24))

        val result = store.begin(scope, "hash-1", now, Duration.ofHours(24))

        assertThat(result).isEqualTo(IdempotencyBeginResult.InProgress)
    }

    @Test
    fun `a scope with a completed response is replayed`() {
        store.begin(scope, "hash-1", now, Duration.ofHours(24))
        val response = StoredResponse(statusCode = 200, contentType = "application/json", body = "ok".toByteArray())
        store.complete(scope, response, now)

        val result = store.begin(scope, "hash-1", now, Duration.ofHours(24))

        assertThat(result).isEqualTo(IdempotencyBeginResult.Completed("hash-1", response))
    }

    @Test
    fun `a released scope may be claimed again`() {
        store.begin(scope, "hash-1", now, Duration.ofHours(24))
        store.release(scope)

        val result = store.begin(scope, "hash-1", now, Duration.ofHours(24))

        assertThat(result).isEqualTo(IdempotencyBeginResult.Began)
    }

    @Test
    fun `an expired in-progress scope may be claimed again`() {
        store.begin(scope, "hash-1", now, Duration.ofHours(24))

        val result = store.begin(scope, "hash-1", now.plus(Duration.ofHours(24).plusSeconds(1)), Duration.ofHours(24))

        assertThat(result).isEqualTo(IdempotencyBeginResult.Began)
    }
}
