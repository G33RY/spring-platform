package com.g33ry.platform.web.idempotency

import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID

private const val STATUS_IN_PROGRESS = "IN_PROGRESS"
private const val STATUS_COMPLETED = "COMPLETED"

/**
 * JDBC-backed [IdempotencyStore] against the `idempotency_keys` table — see
 * `platform/schema/V1__idempotency.sql`, shipped as a resource for consumers to copy
 * into their own Flyway migrations.
 */
class JdbcIdempotencyStore(
    private val jdbcTemplate: JdbcTemplate,
) : IdempotencyStore {
    override fun begin(
        scope: IdempotencyScope,
        requestHash: String,
        now: Instant,
        ttl: Duration,
    ): IdempotencyBeginResult {
        if (tryInsert(scope, requestHash, now, ttl)) return IdempotencyBeginResult.Began

        val existing = findExisting(scope) ?: error("Idempotency row for $scope vanished between insert and read")
        return if (existing.status == STATUS_IN_PROGRESS) {
            IdempotencyBeginResult.InProgress
        } else {
            IdempotencyBeginResult.Completed(existing.requestHash, existing.toStoredResponse())
        }
    }

    override fun complete(
        scope: IdempotencyScope,
        response: StoredResponse,
        now: Instant,
    ) {
        jdbcTemplate.update(
            """
            UPDATE idempotency_keys
            SET status = ?, response_status = ?, response_content_type = ?, response_body = ?, completed_at = ?
            WHERE idempotency_key = ? AND principal_subject = ? AND endpoint = ?
            """.trimIndent(),
            STATUS_COMPLETED,
            response.statusCode,
            response.contentType,
            response.body,
            Timestamp.from(now),
            scope.key,
            scope.principalSubject,
            scope.endpoint,
        )
    }

    override fun release(scope: IdempotencyScope) {
        jdbcTemplate.update(
            """
            DELETE FROM idempotency_keys
            WHERE idempotency_key = ? AND principal_subject = ? AND endpoint = ? AND status = ?
            """.trimIndent(),
            scope.key,
            scope.principalSubject,
            scope.endpoint,
            STATUS_IN_PROGRESS,
        )
    }

    private fun tryInsert(
        scope: IdempotencyScope,
        requestHash: String,
        now: Instant,
        ttl: Duration,
    ): Boolean =
        // The unique constraint on (idempotency_key, principal_subject, endpoint) is the
        // insert-first race decider: losing it is the expected, common case for a retry,
        // not a fault to report — the caller falls back to reading the winning row.
        @Suppress("SwallowedException")
        try {
            jdbcTemplate.update(
                """
                INSERT INTO idempotency_keys
                    (id, idempotency_key, principal_subject, endpoint, request_hash, status, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
                UUID.randomUUID(),
                scope.key,
                scope.principalSubject,
                scope.endpoint,
                requestHash,
                STATUS_IN_PROGRESS,
                Timestamp.from(now),
                Timestamp.from(now.plus(ttl)),
            )
            true
        } catch (e: DataIntegrityViolationException) {
            false
        }

    private fun findExisting(scope: IdempotencyScope): ExistingRow? =
        jdbcTemplate
            .query(
                """
                SELECT status, request_hash, response_status, response_content_type, response_body
                FROM idempotency_keys
                WHERE idempotency_key = ? AND principal_subject = ? AND endpoint = ?
                """.trimIndent(),
                ROW_MAPPER,
                scope.key,
                scope.principalSubject,
                scope.endpoint,
            ).firstOrNull()

    private class ExistingRow(
        val status: String,
        val requestHash: String,
        val responseStatus: Int?,
        val responseContentType: String?,
        val responseBody: ByteArray?,
    ) {
        fun toStoredResponse(): StoredResponse =
            StoredResponse(requireNotNull(responseStatus), responseContentType, responseBody ?: ByteArray(0))
    }

    private companion object {
        val ROW_MAPPER =
            RowMapper { rs: ResultSet, _: Int ->
                ExistingRow(
                    status = rs.getString("status"),
                    requestHash = rs.getString("request_hash"),
                    responseStatus = rs.getObject("response_status") as Int?,
                    responseContentType = rs.getString("response_content_type"),
                    responseBody = rs.getBytes("response_body"),
                )
            }
    }
}
