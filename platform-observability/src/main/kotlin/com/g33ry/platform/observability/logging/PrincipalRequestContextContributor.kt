package com.g33ry.platform.observability.logging

import com.g33ry.platform.core.security.AppPrincipal
import jakarta.servlet.http.HttpServletRequest
import org.springframework.security.core.context.SecurityContextHolder

/**
 * The library's default [RequestContextContributor]: adds `principal.subject` when an
 * [AppPrincipal] is authenticated, and nothing otherwise. Deliberately minimal — a project
 * registers its own additional contributor bean(s) for anything more (tenant, region, ...).
 */
class PrincipalRequestContextContributor : RequestContextContributor {
    override fun contribute(request: HttpServletRequest): Map<String, String> {
        val principal = SecurityContextHolder.getContext().authentication?.principal as? AppPrincipal
        return principal?.let { mapOf(PRINCIPAL_SUBJECT_KEY to it.subject) }.orEmpty()
    }

    companion object {
        const val PRINCIPAL_SUBJECT_KEY = "principal.subject"
    }
}
