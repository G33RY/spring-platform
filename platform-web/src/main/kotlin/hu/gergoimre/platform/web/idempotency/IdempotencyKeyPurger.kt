package hu.gergoimre.platform.web.idempotency

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.context.SmartLifecycle
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

private const val BATCH_SIZE = 1000
private const val MAX_BATCHES_PER_RUN = 100
private const val QUERY_TIMEOUT_SECONDS = 30
private const val SHUTDOWN_WAIT_SECONDS = 5L

// SKIP LOCKED: several instances purging at once each take different rows instead of
// waiting on one another's locks.
private val DELETE_EXPIRED_BATCH =
    """
    DELETE FROM idempotency_keys
    WHERE id IN (
        SELECT id FROM idempotency_keys
        WHERE expires_at <= ?
        ORDER BY expires_at
        LIMIT ?
        FOR UPDATE SKIP LOCKED
    )
    """.trimIndent()

/**
 * Deletes expired rows from `idempotency_keys` on a schedule: once at startup, then every
 * [interval]. A row is deleted once it has been expired for [retention]. Opt in with
 * `platform.web.idempotency.purge.enabled=true`.
 *
 * Each run deletes in batches of 1,000 rows and stops after 100,000, so a large backlog
 * is cleared over several runs rather than in one long transaction. A failed run is
 * logged and the next one runs on schedule.
 */
class IdempotencyKeyPurger(
    jdbcTemplate: JdbcTemplate,
    private val clock: Clock,
    private val retention: Duration,
    private val interval: Duration,
) : SmartLifecycle {
    private val jdbc =
        JdbcTemplate(requireNotNull(jdbcTemplate.dataSource) { "JdbcTemplate has no DataSource" }).apply {
            queryTimeout = QUERY_TIMEOUT_SECONDS
        }

    @Volatile
    private var executor: ScheduledExecutorService? = null

    /** Runs one purge now and returns how many rows it deleted. */
    fun purgeExpired(): Int {
        val cutoff = Timestamp.from(clock.instant().minus(retention))
        var deleted = 0
        var batches = 0
        do {
            val batchDeleted = jdbc.update(DELETE_EXPIRED_BATCH, cutoff, BATCH_SIZE)
            deleted += batchDeleted
            batches++
        } while (batchDeleted == BATCH_SIZE && batches < MAX_BATCHES_PER_RUN)
        return deleted
    }

    override fun start() {
        val scheduler =
            Executors.newSingleThreadScheduledExecutor { task ->
                Thread(task, "platform-idempotency-purge").apply { isDaemon = true }
            }
        scheduler.scheduleWithFixedDelay(::runLogged, 0, interval.toMillis(), TimeUnit.MILLISECONDS)
        executor = scheduler
    }

    override fun stop() {
        executor?.let {
            it.shutdownNow()
            it.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)
        }
        executor = null
    }

    override fun isRunning(): Boolean = executor != null

    private fun runLogged() {
        // A scheduled task that throws is never run again, so one failed run (database
        // down, a timeout) would end purging for the life of the process. The failure is
        // logged and the next run retries; nothing else depends on this run's outcome.
        @Suppress("TooGenericExceptionCaught")
        try {
            val deleted = purgeExpired()
            if (deleted > 0) log.info("Purged {} expired idempotency key(s)", deleted)
        } catch (e: RuntimeException) {
            log.warn("Purging expired idempotency keys failed; retrying in {}", interval, e)
        }
    }

    private companion object {
        val log: Logger = LoggerFactory.getLogger(IdempotencyKeyPurger::class.java)
    }
}
