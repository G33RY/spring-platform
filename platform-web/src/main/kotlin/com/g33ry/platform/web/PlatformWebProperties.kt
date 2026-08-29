package com.g33ry.platform.web

import com.g33ry.platform.web.schema.SchemaManagement
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** Typed configuration for platform-web, under `platform.web.*`. */
@ConfigurationProperties(prefix = "platform.web")
data class PlatformWebProperties(
    val idempotency: Idempotency = Idempotency(),
    val schema: Schema = Schema(),
) {
    data class Idempotency(
        /** Whether the [com.g33ry.platform.web.idempotency.IdempotencyKeyFilter] is wired at all. */
        val enabled: Boolean = true,
        /** How long a completed idempotency record is kept before it may be reused for a new request. */
        val ttl: Duration = Duration.ofHours(DEFAULT_TTL_HOURS),
    ) {
        private companion object {
            const val DEFAULT_TTL_HOURS = 24L
        }
    }

    /** See [com.g33ry.platform.web.schema.PlatformWebSchemaInitializer]. */
    data class Schema(
        val management: SchemaManagement = SchemaManagement.VALIDATE,
    )
}
