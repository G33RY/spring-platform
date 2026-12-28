package hu.gergoimre.platform.examples.multitenant

import org.springframework.stereotype.Component

/**
 * Hardcoded per-tenant demo data. A real app would scope a database query the same
 * way — by [TenantId] — rather than trusting a global table with no tenant filter;
 * see `docs/tenancy.md` for the row-level-security shape that generalizes this.
 */
@Component
class TenantNotesRepository {
    private val notesByTenant =
        mapOf(
            TenantId("acme") to listOf("Acme kickoff notes", "Acme Q3 roadmap"),
            TenantId("globex") to listOf("Globex onboarding notes"),
        )

    fun findAllFor(tenant: TenantId): List<String> = notesByTenant[tenant].orEmpty()
}
