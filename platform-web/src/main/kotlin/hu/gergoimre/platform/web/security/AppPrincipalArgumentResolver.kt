package hu.gergoimre.platform.web.security

import hu.gergoimre.platform.core.security.AppPrincipal
import org.springframework.core.MethodParameter
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer

/**
 * Resolves an [AppPrincipal] controller parameter from the current
 * [org.springframework.security.core.Authentication]'s principal. This resolver only
 * *reads* the principal — platform-security's converter is what builds one and sets it
 * as the `Authentication`'s principal in the first place.
 *
 * Every endpoint that reaches a controller is expected to be behind platform-security's
 * default-deny chain, so a missing principal here indicates a wiring bug rather than a
 * normal request state; [resolveArgument] throws rather than silently returning null.
 */
class AppPrincipalArgumentResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean {
        val type = parameter.parameterType
        return type == AppPrincipal::class.java
    }

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): AppPrincipal {
        val principal = SecurityContextHolder.getContext().authentication?.principal as? AppPrincipal
        return principal
            ?: error("No AppPrincipal on the security context - is this endpoint behind the platform-security chain?")
    }
}
