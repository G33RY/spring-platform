package com.g33ry.platform.examples.multitenant

import com.g33ry.platform.core.security.AppPrincipal
import com.g33ry.platform.observability.logging.RequestContextContributor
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
