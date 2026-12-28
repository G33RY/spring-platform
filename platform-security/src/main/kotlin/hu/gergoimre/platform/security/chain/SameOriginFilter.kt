package hu.gergoimre.platform.security.chain

import hu.gergoimre.platform.security.error.SecurityError
import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.web.filter.OncePerRequestFilter
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URISyntaxException

private const val SEC_FETCH_SITE = "Sec-Fetch-Site"
private val SAFE_METHODS = setOf("GET", "HEAD", "OPTIONS", "TRACE")
private val SAME_ORIGIN_FETCH_SITES = setOf("same-origin", "none")
private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443
private val DEFAULT_PORTS = mapOf("http" to HTTP_PORT, "https" to HTTPS_PORT)

/**
 * Rejects a state-changing request a browser sent from another site, the CSRF defence
 * for an edge where the browser's credentials reach the application on their own
 * (`platform.security.csrf.same-origin`).
 *
 * For an unsafe method (anything but `GET`, `HEAD`, `OPTIONS`, `TRACE`), in order:
 *
 * 1. an `Origin` in [trustedOrigins] (the CORS allow-list, as `CorsConfiguration` parsed
 *    it: one origin per element) passes;
 * 2. `Sec-Fetch-Site: same-origin` or `none` passes, any other value is rejected;
 * 3. a request with neither header is not from a browser and passes;
 * 4. without `Sec-Fetch-Site` (an older browser), any other `Origin` (including `null`)
 *    is rejected when [trustedOrigins] holds a usable origin (or `*`): those are the
 *    application's own origins, and behind a proxy or tunnel the `Host` it receives is an
 *    internal one. Otherwise (empty, or only blank or malformed entries, such as an
 *    unset `${ORIGINS:}` placeholder), an `Origin` whose host and port match the request's
 *    own, as the servlet container reports them (the `Host` header, or the forwarded
 *    host under `server.forward-headers-strategy`), passes instead.
 *
 * A rejection is a `403` [SecurityError.CROSS_SITE_REJECTED] problem.
 */
class SameOriginFilter(
    trustedOrigins: List<String>,
    private val problems: Problems,
    private val objectMapper: JsonMapper,
) : OncePerRequestFilter() {
    private val anyOriginTrusted = "*" in trustedOrigins
    private val trusted = trustedOrigins.mapNotNull { normalizedOrigin(it) }.toSet()
    private val ownOriginsConfigured = anyOriginTrusted || trusted.isNotEmpty()

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        if (request.method.uppercase() in SAFE_METHODS || isSameOrigin(request)) {
            filterChain.doFilter(request, response)
        } else {
            val problem = problems.of(SecurityError.CROSS_SITE_REJECTED, request.locale)
            ProblemResponses.write(response, problem, objectMapper)
        }
    }

    private fun isSameOrigin(request: HttpServletRequest): Boolean {
        val origin = request.getHeader(HttpHeaders.ORIGIN)
        if (origin != null && (anyOriginTrusted || normalizedOrigin(origin) in trusted)) return true
        val fetchSite = request.getHeader(SEC_FETCH_SITE)
        return when {
            fetchSite != null -> fetchSite.lowercase() in SAME_ORIGIN_FETCH_SITES
            origin == null -> true
            ownOriginsConfigured -> false
            else -> originAuthority(origin)?.let { it == requestAuthority(request) } ?: false
        }
    }

    private fun requestAuthority(request: HttpServletRequest): String {
        val port = request.serverPort.takeIf { it > 0 } ?: DEFAULT_PORTS[request.scheme]
        return "${request.serverName}:$port".lowercase()
    }
}

/** `scheme://host:port`, lower-cased, with the default port made explicit; `null` if not a URL. */
private fun normalizedOrigin(origin: String): String? {
    val (scheme, authority) = parse(origin) ?: return null
    return "$scheme://$authority"
}

/** `host:port` of an `Origin` header, with the scheme's default port made explicit. */
private fun originAuthority(origin: String): String? = parse(origin)?.second

private fun parse(origin: String): Pair<String, String>? {
    val uri = uriOrNull(origin)
    val scheme = uri?.scheme?.lowercase()
    val host = uri?.host?.lowercase()
    val port = if (uri?.port == -1) DEFAULT_PORTS[scheme] else uri?.port
    val complete = scheme != null && host != null && port != null
    return if (complete) scheme to "$host:$port" else null
}

// An unparseable Origin (including "null") is simply not same-origin, so the parse
// error carries nothing the caller needs.
@Suppress("SwallowedException")
private fun uriOrNull(origin: String): URI? =
    try {
        URI(origin.trim())
    } catch (e: URISyntaxException) {
        null
    }
