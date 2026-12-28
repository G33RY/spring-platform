package hu.gergoimre.platform.web.idempotency

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.AbstractDataSource
import java.sql.Connection
import java.sql.SQLException
import java.time.Clock
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/** A database that is down: every connection attempt fails and is counted. */
private class UnreachableDataSource : AbstractDataSource() {
    val attempts = AtomicInteger()

    override fun getConnection(): Connection {
        attempts.incrementAndGet()
        throw SQLException("connection refused")
    }

    override fun getConnection(
        username: String?,
        password: String?,
    ): Connection = connection
}

class IdempotencyKeyPurgerScheduleTest {
    @Test
    fun `a failed run does not end the schedule`() {
        val dataSource = UnreachableDataSource()
        val interval = Duration.ofMillis(20)
        val purger = IdempotencyKeyPurger(JdbcTemplate(dataSource), Clock.systemUTC(), Duration.ZERO, interval)

        purger.start()
        try {
            val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
            while (dataSource.attempts.get() < 3 && System.nanoTime() < deadline) Thread.sleep(10)
        } finally {
            purger.stop()
        }

        assertThat(dataSource.attempts.get()).isGreaterThanOrEqualTo(3)
    }
}
