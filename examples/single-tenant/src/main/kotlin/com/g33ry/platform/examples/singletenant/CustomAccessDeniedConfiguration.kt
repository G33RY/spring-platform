package com.g33ry.platform.examples.singletenant

import com.fasterxml.jackson.databind.ObjectMapper
import com.g33ry.platform.web.error.Problems
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.security.web.access.AccessDeniedHandler

/**
 * Demonstrates overriding a platform-security bean - see
 * docs/guides/overriding-beans.md. Adds a `supportUrl` property to a 403 raised at the
 * filter-chain level, reusing the injected [Problems] bean so the rest of the shape
 * (code/traceId/timestamp) stays identical to the library's own default.
 *
 * Does NOT affect a `@HasAuthority` (method security) denial - that is an
 * AccessDeniedException thrown inside the controller call, rendered by
 * `FrameworkExceptionHandler.onDenied()` instead. See
 * `CustomAccessDeniedConfigurationTest` for a direct test of this bean, and
 * `OrdersControllerTest`'s `a caller without the charge authority is forbidden` for the
 * method-security path this override does not touch.
 */
@Configuration
class CustomAccessDeniedConfiguration {
    @Bean
    fun problemDetailAccessDeniedHandler(
        problems: Problems,
        objectMapper: ObjectMapper,
    ): AccessDeniedHandler =
        AccessDeniedHandler { _, response, _ ->
            val body =
                problems.of(HttpStatus.FORBIDDEN, "Forbidden", "auth.forbidden") {
                    setProperty("supportUrl", "https://support.example.com")
                }
            response.status = HttpStatus.FORBIDDEN.value()
            response.contentType = "application/problem+json"
            objectMapper.writeValue(response.writer, body)
        }
}
