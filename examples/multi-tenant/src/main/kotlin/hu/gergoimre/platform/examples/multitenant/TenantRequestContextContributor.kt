package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.observability.logging.RequestContextContributor
import jakarta.servlet.http.HttpServletRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.core.context.SecurityContextHolder

/**
 * The tenancy extension seam from docs/tenancy.md, applied for real: adds a `tenant`
 * MDC key so every log line during a request is attributable to a tenant, without
 * platform-observability ever knowing tenants exist.
 */
class TenantRequestContextContributor : RequestContextContributor {
    override fun contribute(request: HttpServletRequest): Map<String, String> {
        val principal = SecurityContextHolder.getContext().authentication?.principal as? AppPrincipal
        return principal?.let { mapOf("tenant" to it.tenantId.value) }.orEmpty()
    }
}

@Configuration
class TenantContextConfiguration {
    @Bean
    fun tenantRequestContextContributor(): RequestContextContributor = TenantRequestContextContributor()
}
