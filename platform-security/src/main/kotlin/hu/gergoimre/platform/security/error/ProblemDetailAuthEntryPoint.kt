package hu.gergoimre.platform.security.error

import hu.gergoimre.platform.web.error.FrameworkError
import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import tools.jackson.databind.json.JsonMapper

/**
 * Renders a `401` with the same [Problems] shape platform-web's `FrameworkExceptionHandler`
 * uses, so the body looks identical whether the filter chain or a controller-level
 * denial produced it.
 *
 * Adds the challenge RFC 6750 asks of a bearer-token resource server,
 * `WWW-Authenticate: Bearer`. It carries no `error` parameter, so a missing token, an
 * invalid one and a valid one for a caller who is not provisioned stay indistinguishable.
 */
class ProblemDetailAuthEntryPoint(
    private val problems: Problems,
    private val objectMapper: JsonMapper,
) : AuthenticationEntryPoint {
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        val body = problems.of(FrameworkError.UNAUTHORIZED, request.locale)
        ProblemResponses.write(response, body, objectMapper)
    }
}
