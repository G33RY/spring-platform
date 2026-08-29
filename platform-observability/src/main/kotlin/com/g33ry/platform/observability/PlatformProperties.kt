package com.g33ry.platform.observability

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Deployment-level context shared by every observability signal this artifact
 * configures — currently the `environment` common metric tag (paired with
 * `spring.application.name` for the `application` tag) and which [java.time.Clock]
 * mode to wire (see [com.g33ry.platform.observability.time.PlatformClockAutoConfiguration]).
 */
@ConfigurationProperties(prefix = "platform")
data class PlatformProperties(
    /** The deployment environment, e.g. `"production"`, `"staging"` — tagged onto every metric. */
    val environment: String = "local",
    /**
     * `"system"` (default) wires [java.time.Clock.systemUTC]; a project overrides the
     * `Clock` bean directly for anything else.
     */
    val clock: String = "system",
)
