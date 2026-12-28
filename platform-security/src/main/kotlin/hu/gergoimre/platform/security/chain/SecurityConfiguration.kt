package hu.gergoimre.platform.security.chain

import hu.gergoimre.platform.security.PlatformSecurityProperties
import hu.gergoimre.platform.security.edge.EdgeJwtCustomizer
import hu.gergoimre.platform.security.error.ProblemDetailCorsProcessor
import hu.gergoimre.platform.web.error.Problems
import org.springframework.beans.factory.ListableBeanFactory
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.security.web.DefaultSecurityFilterChain
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.security.web.util.matcher.AnyRequestMatcher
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
 * `hu.gergoimre.platform.security.edge`, reaching this chain only through the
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

    /**
     * Chain 2: the API. Header-authenticated, stateless, default-deny.
     *
     * By default it covers every request. With `platform.security.api.path-patterns` it
     * covers only those paths, and an application chain (any `SecurityFilterChain` bean
     * with a lower precedence, i.e. the default order) serves the rest, e.g. an SPA with
     * its own Content-Security-Policy. [apiChainCoverageGuard] refuses to boot if there
     * is none. Left at the default the chain matches any request, so Spring Security
     * itself rejects an application chain this one would shadow.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    // A @Bean method's parameters are the chain's injected collaborators; grouping them
    // into a holder type would only hide what the chain depends on. The spreads pass
    // short configured path lists to String-vararg matchers, once at boot.
    @Suppress("LongParameterList", "SpreadOperator")
    fun apiChain(
        http: HttpSecurity,
        // required: no bean (no edge selected), no boot.
        edgeJwt: EdgeJwtCustomizer,
        properties: PlatformSecurityProperties,
        authEntryPoint: AuthenticationEntryPoint,
        accessDeniedHandler: AccessDeniedHandler,
        problems: Problems,
        objectMapper: JsonMapper,
    ): SecurityFilterChain {
        // Built once: the same-origin check reads the origins exactly as CORS parsed them
        // (split at commas, trimmed, trailing slash removed), not the raw property list.
        val cors = corsConfiguration(properties.cors)
        return http
            .apply {
                val api = properties.api
                if (!api.coversAllPaths()) securityMatcher(*api.pathPatterns.toTypedArray())
            }
            // No CSRF token: there is no session or form login to protect. Where the edge
            // turns a browser cookie into the authentication header (Cloudflare Access),
            // SameOriginFilter below rejects cross-site writes instead.
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .headers {
                it.contentSecurityPolicy { csp -> csp.policyDirectives("default-src 'none'") }
                it.httpStrictTransportSecurity { hsts -> hsts.includeSubDomains(true) }
                it.frameOptions { frame -> frame.deny() }
            }.addFilter(corsFilter(cors, ProblemDetailCorsProcessor(problems, objectMapper)))
            .apply {
                if (properties.sameOriginCheckEnabled()) {
                    val sameOrigin = SameOriginFilter(cors.allowedOrigins.orEmpty(), problems, objectMapper)
                    addFilterAfter(sameOrigin, CorsFilter::class.java)
                }
            }.authorizeHttpRequests {
                val publicPaths = properties.api.publicPaths
                if (publicPaths.isNotEmpty()) it.requestMatchers(*publicPaths.toTypedArray()).permitAll()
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
    }

    /**
     * Refuses to boot when `platform.security.api.path-patterns` leaves paths outside
     * the API chain and no application `SecurityFilterChain` matches every request to
     * take them (a chain limited by its own `securityMatcher` does not): those requests
     * would pass through no security filter at all, with no authentication and
     * no security headers.
     */
    @Bean
    fun apiChainCoverageGuard(
        properties: PlatformSecurityProperties,
        beanFactory: ListableBeanFactory,
    ): SmartInitializingSingleton =
        SmartInitializingSingleton {
            val api = properties.api
            if (api.coversAllPaths()) return@SmartInitializingSingleton
            val applicationChains =
                (beanFactory.getBeanNamesForType(SecurityFilterChain::class.java).toSet() - PLATFORM_CHAINS)
                    .map { beanFactory.getBean(it, SecurityFilterChain::class.java) }
            check(applicationChains.any { it.matchesEveryRequest() }) {
                "platform.security.api.path-patterns=${api.pathPatterns} leaves every other path outside the " +
                    "API chain, and no other SecurityFilterChain bean matches every request, so some paths " +
                    "would pass through no security at all. Declare a chain without a securityMatcher (for " +
                    "example an SPA chain) or leave path-patterns unset."
            }
        }

    // A chain built without securityMatcher(...) matches through AnyRequestMatcher.
    private fun SecurityFilterChain.matchesEveryRequest(): Boolean =
        (this as? DefaultSecurityFilterChain)?.requestMatcher is AnyRequestMatcher

    // A CorsFilter of our own rather than http.cors { }: CorsConfigurer offers no way to
    // set the CorsProcessor, and the default one answers a rejection in plain text.
    private fun corsFilter(
        configuration: CorsConfiguration,
        processor: CorsProcessor,
    ): CorsFilter = CorsFilter(corsConfigurationSource(configuration)).apply { setCorsProcessor(processor) }

    private fun corsConfiguration(cors: PlatformSecurityProperties.Cors): CorsConfiguration =
        CorsConfiguration().apply {
            allowedOrigins = cors.allowedOrigins
            allowedMethods = cors.allowedMethods
            allowedHeaders = cors.allowedHeaders
            allowCredentials = cors.allowCredentials
        }

    private fun corsConfigurationSource(configuration: CorsConfiguration): CorsConfigurationSource =
        UrlBasedCorsConfigurationSource().apply { registerCorsConfiguration("/**", configuration) }

    private companion object {
        val PLATFORM_CHAINS = setOf("managementChain", "apiChain")
    }
}
