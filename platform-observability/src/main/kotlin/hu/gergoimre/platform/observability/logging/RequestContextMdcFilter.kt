package hu.gergoimre.platform.observability.logging

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.web.filter.OncePerRequestFilter

/**
 * Stamps every registered [RequestContextContributor]'s keys onto the SLF4J MDC for the
 * duration of a request, so they appear in every log line the request produces.
 * `traceId`/`spanId` are already on the MDC by the time this filter runs (Spring Boot's
 * own tracing-aware logging support handles those); this filter adds everything else.
 *
 * Keys are always removed in a `finally` block — a leaked MDC entry on a pooled thread
 * attributes one request's log lines to the next request that thread serves, which is
 * both a debugging nightmare and (when a contributor adds anything personally
 * identifying) a privacy incident.
 */
class RequestContextMdcFilter(
    private val contributors: List<RequestContextContributor>,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val addedKeys = mutableSetOf<String>()
        try {
            contributors.forEach { contributor ->
                contributor.contribute(request).forEach { (key, value) ->
                    MDC.put(key, value)
                    addedKeys += key
                }
            }
            filterChain.doFilter(request, response)
        } finally {
            addedKeys.forEach(MDC::remove)
        }
    }
}
