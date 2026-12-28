package hu.gergoimre.platform.examples.singletenant

import hu.gergoimre.platform.web.error.FrameworkError
import hu.gergoimre.platform.web.error.ProblemResponses
import hu.gergoimre.platform.web.error.Problems
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.web.access.AccessDeniedHandler
import tools.jackson.databind.json.JsonMapper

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
        objectMapper: JsonMapper,
    ): AccessDeniedHandler =
        AccessDeniedHandler { request, response, _ ->
            val body =
                problems.of(
                    FrameworkError.FORBIDDEN,
                    request.locale,
                    properties = mapOf("supportUrl" to "https://support.example.com"),
                )
            ProblemResponses.write(response, body, objectMapper)
        }
}
