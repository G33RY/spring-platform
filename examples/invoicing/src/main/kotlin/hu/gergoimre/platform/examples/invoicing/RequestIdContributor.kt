package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.observability.logging.RequestContextContributor
import jakarta.servlet.http.HttpServletRequest
import org.springframework.stereotype.Component

private const val MAX_REQUEST_ID_LENGTH = 64
private val SAFE_REQUEST_ID = Regex("[A-Za-z0-9._-]+")

/**
 * Adds the caller's `X-Request-Id` to every log line of the request (MDC key `request.id`),
 * next to the library's own `principal.subject`. The header is caller input, so only a
 * short, plain value is accepted; anything else is left out rather than logged.
 */
@Component
class RequestIdContributor : RequestContextContributor {
    override fun contribute(request: HttpServletRequest): Map<String, String> {
        val requestId = request.getHeader("X-Request-Id") ?: return emptyMap()
        val safe = requestId.length <= MAX_REQUEST_ID_LENGTH && SAFE_REQUEST_ID.matches(requestId)
        return if (safe) mapOf("request.id" to requestId) else emptyMap()
    }
}
