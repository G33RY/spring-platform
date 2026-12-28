package hu.gergoimre.platform.security.error

import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.server.ServerHttpResponse
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.DefaultCorsProcessor
import tools.jackson.databind.json.JsonMapper

/**
 * Spring's CORS checks, with a rejected request answered as a `403`
 * [SecurityError.CORS_REJECTED] problem instead of Spring's plain-text
 * `Invalid CORS request`.
 */
class ProblemDetailCorsProcessor(
    private val problems: Problems,
    private val objectMapper: JsonMapper,
) : DefaultCorsProcessor() {
    override fun processRequest(
        config: CorsConfiguration?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): Boolean {
        val accepted = super.processRequest(config, request, response)
        if (!accepted) {
            ProblemResponses.write(response, problems.of(SecurityError.CORS_REJECTED, request.locale), objectMapper)
        }
        return accepted
    }

    // DefaultCorsProcessor returns false from processRequest exactly when it calls this,
    // and writes its plain-text body here; processRequest writes the problem instead.
    override fun rejectRequest(response: ServerHttpResponse) = Unit
}
