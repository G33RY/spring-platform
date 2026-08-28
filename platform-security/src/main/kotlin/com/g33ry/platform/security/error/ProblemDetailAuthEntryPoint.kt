package com.g33ry.platform.security.error

import com.fasterxml.jackson.databind.ObjectMapper
import com.g33ry.platform.web.error.Problems
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint

private const val PROBLEM_JSON = "application/problem+json"

/**
 * Renders a `401` with the same [Problems] shape platform-web's `FrameworkExceptionHandler`
 * uses, so the body looks identical whether the filter chain or a controller-level
 * denial produced it.
 */
class ProblemDetailAuthEntryPoint(
    private val problems: Problems,
    private val objectMapper: ObjectMapper,
) : AuthenticationEntryPoint {
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        val body = problems.of(HttpStatus.UNAUTHORIZED, "Unauthorized", "auth.unauthorized")
        response.status = HttpStatus.UNAUTHORIZED.value()
        response.characterEncoding = Charsets.UTF_8.name()
        response.contentType = PROBLEM_JSON
        objectMapper.writeValue(response.writer, body)
    }
}
