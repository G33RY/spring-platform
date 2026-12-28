package hu.gergoimre.platform.security

import hu.gergoimre.platform.security.schema.SchemaManagement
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
    val csrf: Csrf = Csrf(),
    val api: Api = Api(),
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
     * The management chain's allow-list. Only these Actuator endpoint ids are reachable,
     * with no authentication; every other endpoint is denied, signed in or not. Without a
     * separate `management.server.port` they are reachable on the application's own port.
     * See docs/operations.md "Management port" before adding a write-capable endpoint
     * (e.g. `loggers`) here.
     */
    data class Management(
        val permittedEndpoints: List<String> = listOf("health", "info", "prometheus"),
    )

    /**
     * The API chain's CSRF defence. [sameOrigin] turns on
     * [hu.gergoimre.platform.security.chain.SameOriginFilter]; unset means "on for an edge
     * where the browser's credentials reach the application by themselves" (see
     * [sameOriginCheckEnabled]).
     */
    data class Csrf(
        val sameOrigin: Boolean? = null,
    )

    /**
     * Whether the API chain runs the same-origin check: [Csrf.sameOrigin] if set, else
     * on for `cloudflare` and `composite`. Behind Cloudflare Access the browser's
     * `CF_Authorization` cookie becomes the `Cf-Access-Jwt-Assertion` header at the edge,
     * so a request a foreign page makes the browser send can arrive authenticated. The
     * `oidc` and `local` edges take a bearer token only the application's own code adds.
     */
    fun sameOriginCheckEnabled(): Boolean = csrf.sameOrigin ?: (edge in AMBIENT_CREDENTIAL_EDGES)

    /**
     * Which requests the API chain covers. [pathPatterns] narrows the chain (default:
     * every request); the paths it leaves out need a `SecurityFilterChain` of the
     * application's own, or the application refuses to boot. [publicPaths] are inside
     * the chain, with its headers, CORS and same-origin check, but need no
     * authentication. Both take Spring `PathPattern` syntax.
     */
    data class Api(
        val pathPatterns: List<String> = listOf(ALL_PATHS),
        val publicPaths: List<String> = emptyList(),
    ) {
        init {
            require(pathPatterns.isNotEmpty()) {
                "platform.security.api.path-patterns must not be empty - leave it unset to cover every request"
            }
        }

        /** Whether the chain covers every request, the default. */
        fun coversAllPaths(): Boolean = pathPatterns == listOf(ALL_PATHS)
    }

    /** See [hu.gergoimre.platform.security.schema.PlatformSecuritySchemaInitializer]. */
    data class Schema(
        val management: SchemaManagement = SchemaManagement.VALIDATE,
    )

    companion object {
        const val EDGE_CLOUDFLARE = "cloudflare"
        const val EDGE_OIDC = "oidc"
        const val EDGE_LOCAL = "local"
        const val EDGE_COMPOSITE = "composite"

        private const val ALL_PATHS = "/**"
        private val AMBIENT_CREDENTIAL_EDGES = setOf(EDGE_CLOUDFLARE, EDGE_COMPOSITE)
    }
}
