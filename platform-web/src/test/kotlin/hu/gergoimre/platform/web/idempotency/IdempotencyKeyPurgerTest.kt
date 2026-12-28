package hu.gergoimre.platform.web.idempotency

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.SimpleDriverDataSource
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

private val NOW: Instant = Instant.parse("2026-12-01T12:00:00Z")

@Testcontainers
class IdempotencyKeyPurgerTest {
    private lateinit var jdbcTemplate: JdbcTemplate

    @BeforeEach
    fun createSchema() {
        val dataSource =
            SimpleDriverDataSource(org.postgresql.Driver(), postgres.jdbcUrl, postgres.username, postgres.password)
        jdbcTemplate = JdbcTemplate(dataSource)
        jdbcTemplate.execute("DROP TABLE IF EXISTS idempotency_keys")
        ResourceDatabasePopulator(ClassPathResource("platform/web/schema/V1__idempotency.sql")).execute(dataSource)
    }

    private fun insertRows(
        count: Int,
        expiresAt: Instant,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO idempotency_keys
                (id, idempotency_key, principal_subject, endpoint, request_hash, status, created_at, expires_at)
            SELECT gen_random_uuid(), 'key-' || gen_random_uuid(), 'user', 'POST /orders', 'hash', 'COMPLETED', ?, ?
            FROM generate_series(1, ?)
            """.trimIndent(),
            Timestamp.from(expiresAt.minus(Duration.ofHours(24))),
            Timestamp.from(expiresAt),
            count,
        )
    }

    private fun remaining(): Int {
        val count = jdbcTemplate.queryForObject("SELECT count(*) FROM idempotency_keys", Int::class.java)
        return checkNotNull(count)
    }

    private fun purger(retention: Duration = Duration.ZERO) =
        IdempotencyKeyPurger(jdbcTemplate, Clock.fixed(NOW, ZoneOffset.UTC), retention, Duration.ofHours(1))

    @Test
    fun `deletes expired rows and keeps the ones still valid`() {
        insertRows(3, expiresAt = NOW.minusSeconds(1))
        insertRows(1, expiresAt = NOW)
        insertRows(2, expiresAt = NOW.plusSeconds(1))

        val deleted = purger().purgeExpired()

        assertThat(deleted).isEqualTo(4)
        assertThat(remaining()).isEqualTo(2)
    }

    @Test
    fun `keeps an expired row until it has been expired for the retention`() {
        insertRows(1, expiresAt = NOW.minus(Duration.ofDays(8)))
        insertRows(1, expiresAt = NOW.minus(Duration.ofDays(6)))

        val deleted = purger(retention = Duration.ofDays(7)).purgeExpired()

        assertThat(deleted).isEqualTo(1)
        assertThat(remaining()).isEqualTo(1)
    }

    @Test
    fun `a backlog larger than one batch is deleted in batches within one run`() {
        insertRows(2_500, expiresAt = NOW.minus(Duration.ofDays(1)))

        val deleted = purger().purgeExpired()

        assertThat(deleted).isEqualTo(2_500)
        assertThat(remaining()).isZero()
    }

    @Test
    fun `once started it purges without being called`() {
        insertRows(5, expiresAt = NOW.minusSeconds(1))
        val purger = purger()

        purger.start()
        try {
            val deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos()
            while (remaining() > 0 && System.nanoTime() < deadline) Thread.sleep(50)
        } finally {
            purger.stop()
        }

        assertThat(remaining()).isZero()
        assertThat(purger.isRunning).isFalse()
    }

    companion object {
        @Container
        @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine")
    }
}
