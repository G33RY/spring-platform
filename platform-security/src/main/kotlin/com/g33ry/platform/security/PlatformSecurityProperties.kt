package com.g33ry.platform.security

import com.g33ry.platform.security.schema.SchemaManagement
import org.springframework.boot.context.properties.ConfigurationProperties

/** Typed configuration for platform-security, under `platform.security.*`. */
@ConfigurationProperties(prefix = "platform.security")
data class PlatformSecurityProperties(
    /**
     * Which edge is active: `"cloudflare"`, `"oidc"`, `"local"`, or `"composite"`. No
     * default — an unset or unrecognized value refuses to boot.
     */
    val edge: String? = null,
    val cors: Cors = Cors(),
    val access: CloudflareAccess = CloudflareAccess(),
    val local: Local = Local(),
    val google: GoogleIdentity = GoogleIdentity(),
    val management: Management = Management(),
    val schema: Schema = Schema(),
) {
    /**
     * The API chain's CORS allow-list. Empty [allowedOrigins] means CORS is not
     * configured (no cross-origin browser access).
     */
    data class Cors(
        val allowedOrigins: List<String> = emptyList(),
        val allowedMethods: List<String> = listOf("GET", "POST", "PUT", "PATCH", "DELETE"),
        val allowedHeaders: List<String> = listOf("*"),
        val allowCredentials: Boolean = false,
    )

    /**
     * Required when `edge=cloudflare`. Optional when `edge=composite`: absent
     * `team-domain` means that deployment has no Cloudflare Access in front of it
     * (Google tokens only); if `team-domain` is set, `aud-tag` is then required too.
     */
    data class CloudflareAccess(
        val teamDomain: String? = null,
        val audTag: String? = null,
    )

    /** Used when `edge=local`. */
    data class Local(
        val issuer: String = "local-edge",
        val audience: String = "local",
    )

    /**
     * Required when `edge=composite`. Google issues a distinct native OAuth client per
     * platform (web, iOS, Android), so tokens legitimately arrive with different
     * audiences — every configured value is accepted, not just one.
     */
    data class GoogleIdentity(
        val audiences: List<String> = emptyList(),
    )

    /**
     * The management chain's allow-list. Only these Actuator endpoint ids are reachable
     * without authentication on the management port; every other endpoint requires
     * authentication. See README's "Management port" section before adding a
     * write-capable endpoint (e.g. `durabletasks`) here.
     */
    data class Management(
        val permittedEndpoints: List<String> = listOf("health", "info", "prometheus"),
    )

    /** See [com.g33ry.platform.security.schema.PlatformSecuritySchemaInitializer]. */
    data class Schema(
        val management: SchemaManagement = SchemaManagement.VALIDATE,
    )

    companion object {
        const val EDGE_CLOUDFLARE = "cloudflare"
        const val EDGE_OIDC = "oidc"
        const val EDGE_LOCAL = "local"
        const val EDGE_COMPOSITE = "composite"
    }
}
