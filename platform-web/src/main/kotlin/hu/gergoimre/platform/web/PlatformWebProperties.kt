package hu.gergoimre.platform.web

import hu.gergoimre.platform.web.schema.SchemaManagement
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.util.unit.DataSize
import java.time.Duration

/** Typed configuration for platform-web, under `platform.web.*`. */
@ConfigurationProperties(prefix = "platform.web")
data class PlatformWebProperties(
    val idempotency: Idempotency = Idempotency(),
    val schema: Schema = Schema(),
    val json: Json = Json(),
) {
    data class Idempotency(
        /** Whether the [hu.gergoimre.platform.web.idempotency.IdempotencyKeyFilter] is wired at all. */
        val enabled: Boolean = true,
        /** How long a completed idempotency record is kept before it may be reused for a new request. */
        val ttl: Duration = Duration.ofHours(DEFAULT_TTL_HOURS),
        /**
         * The largest request body a keyed, non-multipart request may carry; a larger one
         * is answered `413` before it is read into memory. Multipart parts are streamed and
         * bounded by `spring.servlet.multipart.*` instead.
         */
        val maxBodySize: DataSize = DataSize.ofMegabytes(DEFAULT_MAX_BODY_MEGABYTES),
        val purge: Purge = Purge(),
    ) {
        init {
            require(maxBodySize.toBytes() > 0) { "platform.web.idempotency.max-body-size must be positive" }
        }

        private companion object {
            const val DEFAULT_TTL_HOURS = 24L
            const val DEFAULT_MAX_BODY_MEGABYTES = 1L
        }
    }

    /**
     * The scheduled [hu.gergoimre.platform.web.idempotency.IdempotencyKeyPurger]. Off by
     * default: without it an expired row is deleted only when the same key is used again.
     */
    data class Purge(
        val enabled: Boolean = false,
        /** How long a row is kept after it expires before the purge deletes it. */
        val retention: Duration = Duration.ZERO,
        /** The delay between the end of one purge run and the start of the next. */
        val interval: Duration = Duration.ofHours(1),
    ) {
        init {
            require(!retention.isNegative) { "platform.web.idempotency.purge.retention must not be negative" }
            require(interval.isPositive) { "platform.web.idempotency.purge.interval must be positive" }
        }
    }

    /** JSON settings, under `platform.web.json.*`. */
    data class Json(
        val money: JsonMoney = JsonMoney(),
    )

    /**
     * Whether the `platformMoneyJacksonModule` bean is registered, so Boot's `JsonMapper`
     * writes `Money` as `{"amount":"10.00","currency":"EUR"}`.
     */
    data class JsonMoney(
        val enabled: Boolean = true,
    )

    /** See [hu.gergoimre.platform.web.schema.PlatformWebSchemaInitializer]. */
    data class Schema(
        val management: SchemaManagement = SchemaManagement.VALIDATE,
    )
}
