package com.g33ry.platform.security.chain

import com.g33ry.platform.security.PlatformSecurityProperties
import com.g33ry.platform.security.edge.EdgeJwtCustomizer
import com.g33ry.platform.security.error.ProblemDetailCorsProcessor
import com.g33ry.platform.web.error.Problems
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.security.web.util.matcher.RequestMatcher
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.CorsProcessor
import org.springframework.web.cors.UrlBasedCorsConfigurationSource
import org.springframework.web.filter.CorsFilter
import tools.jackson.databind.json.JsonMapper

/**
 * ONE chain, in every environment, for every edge. Nothing in here is
 * profile-conditional. What differs between Cloudflare, OIDC and local is which
 * `JwtDecoder`, `BearerTokenResolver` and principal-converter beans exist — all in
 * `com.g33ry.platform.security.edge`, reaching this chain only through the
 * [EdgeJwtCustomizer] seam so no JWT type is named here. If no edge is selected the
 * context fails to start; it never silently opens.
 */
@Configuration
@EnableWebSecurity
class SecurityConfiguration {
    /**
     * Chain 1, evaluated first: the management port. Actuator is reachable only on the
     * internal network in a real deployment (a separate `management.server.port`), so
     * it is open here — a default-deny chain that also covered it would 401 the
     * orchestrator's readiness probe and the pod would never become ready.
     *
     * Spring Boot does not isolate filter chains per port — both chains are evaluated
     * against every request regardless of which port it arrived on — which is why this
     * chain is matched with [EndpointRequest] rather than a port, and why it is
     * ordered first (spring-boot#50355).
     *
     * The permitted endpoint ids come from [PlatformSecurityProperties.Management.permittedEndpoints]
     * (default `health`, `info`, `prometheus`) — see README's "Management port" section
     * before widening this list.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun managementChain(
        http: HttpSecurity,
        properties: PlatformSecurityProperties,
        authEntryPoint: AuthenticationEntryPoint,
        accessDeniedHandler: AccessDeniedHandler,
    ): SecurityFilterChain =
        http
            .securityMatcher(EndpointRequest.toAnyEndpoint())
            .authorizeHttpRequests {
                it.requestMatchers(permittedEndpointsMatcher(properties)).permitAll()
                it.anyRequest().denyAll()
            }.csrf { it.disable() }
            .exceptionHandling {
                it.authenticationEntryPoint(authEntryPoint)
                it.accessDeniedHandler(accessDeniedHandler)
            }.build()

    // EndpointRequest.to(*emptyArray()) does NOT mean "match nothing" - an empty
    // `includes` list makes EndpointRequestMatcher fall back to every mapped endpoint
    // path, i.e. "match everything" - so an empty configured list needs its own
    // never-match matcher instead of being handed to EndpointRequest.to at all.
    // EndpointRequest.to takes a String vararg; the list is tiny and read once at boot.
    @Suppress("SpreadOperator")
    private fun permittedEndpointsMatcher(properties: PlatformSecurityProperties): RequestMatcher {
        val permitted = properties.management.permittedEndpoints
        return if (permitted.isEmpty()) RequestMatcher { false } else EndpointRequest.to(*permitted.toTypedArray())
    }

    /** Chain 2: the API. Header-authenticated, stateless, default-deny. */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    // A @Bean method's parameters are the chain's injected collaborators; grouping them
    // into a holder type would only hide what the chain depends on.
    @Suppress("LongParameterList")
    fun apiChain(
        http: HttpSecurity,
        // required: no bean (no edge selected), no boot.
        edgeJwt: EdgeJwtCustomizer,
        properties: PlatformSecurityProperties,
        authEntryPoint: AuthenticationEntryPoint,
        accessDeniedHandler: AccessDeniedHandler,
        problems: Problems,
        objectMapper: JsonMapper,
    ): SecurityFilterChain =
        http
            // No CSRF token: there is no session or form login to protect. Where the edge
            // turns a browser cookie into the authentication header (Cloudflare Access),
            // SameOriginFilter below rejects cross-site writes instead.
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .headers {
                it.contentSecurityPolicy { csp -> csp.policyDirectives("default-src 'none'") }
                it.httpStrictTransportSecurity { hsts -> hsts.includeSubDomains(true) }
                it.frameOptions { frame -> frame.deny() }
            }.addFilter(corsFilter(properties.cors, ProblemDetailCorsProcessor(problems, objectMapper)))
            .apply {
                if (properties.sameOriginCheckEnabled()) {
                    val sameOrigin = SameOriginFilter(properties.cors.allowedOrigins, problems, objectMapper)
                    addFilterAfter(sameOrigin, CorsFilter::class.java)
                }
            }.authorizeHttpRequests {
                // Default-deny: a new endpoint is closed until someone opens it. The
                // failure mode of forgetting is a support ticket, not a breach.
                it.anyRequest().authenticated()
            }.oauth2ResourceServer { resourceServer ->
                resourceServer.jwt(edgeJwt)
                // BearerTokenAuthenticationFilter has its own entry point (the token-present
                // failure path: bad signature, expired, not provisioned); it must be set
                // here as well as on exceptionHandling (the no-token path).
                resourceServer.authenticationEntryPoint(authEntryPoint)
                resourceServer.accessDeniedHandler(accessDeniedHandler)
            }.exceptionHandling {
                it.authenticationEntryPoint(authEntryPoint)
                it.accessDeniedHandler(accessDeniedHandler)
            }.build()

    // A CorsFilter of our own rather than http.cors { }: CorsConfigurer offers no way to
    // set the CorsProcessor, and the default one answers a rejection in plain text.
    private fun corsFilter(
        cors: PlatformSecurityProperties.Cors,
        processor: CorsProcessor,
    ): CorsFilter = CorsFilter(corsConfigurationSource(cors)).apply { setCorsProcessor(processor) }

    private fun corsConfigurationSource(cors: PlatformSecurityProperties.Cors): CorsConfigurationSource {
        val configuration =
            CorsConfiguration().apply {
                allowedOrigins = cors.allowedOrigins
                allowedMethods = cors.allowedMethods
                allowedHeaders = cors.allowedHeaders
                allowCredentials = cors.allowCredentials
            }
        return UrlBasedCorsConfigurationSource().apply { registerCorsConfiguration("/**", configuration) }
    }
}
