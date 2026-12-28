package hu.gergoimre.platform.observability.time

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.ZoneId
import java.time.ZoneOffset

/** Configuration of the default `Clock` bean, under `platform.clock.*`. */
@ConfigurationProperties(prefix = "platform.clock")
data class PlatformClockProperties(
    /**
     * The zone of the `Clock` bean: the one `LocalDate.now(clock)` and
     * `ZonedDateTime.now(clock)` use, e.g. `Europe/Budapest` for an application whose
     * business day is local. `clock.instant()` does not depend on it.
     */
    val zone: ZoneId = ZoneOffset.UTC,
)
