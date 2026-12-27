package com.g33ry.platform.observability

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Deployment-level context shared by every observability signal this artifact
 * configures — currently the `environment` common metric tag (paired with
 * `spring.application.name` for the `application` tag). The `Clock` bean's settings are
 * [com.g33ry.platform.observability.time.PlatformClockProperties], under `platform.clock.*`.
 */
@ConfigurationProperties(prefix = "platform")
data class PlatformProperties(
    /** The deployment environment, e.g. `"production"`, `"staging"` — tagged onto every metric. */
    val environment: String = "local",
)
