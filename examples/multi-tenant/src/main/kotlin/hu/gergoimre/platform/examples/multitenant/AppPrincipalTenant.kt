package hu.gergoimre.platform.examples.multitenant

import hu.gergoimre.platform.core.security.AppPrincipal

/**
 * The one line that adds multi-tenancy on top of a tenant-agnostic library: this app
 * decides that its principals' `tenant` attribute — populated by
 * [InMemoryPrincipalDirectory] — is the tenant id. spring-platform itself never sees
 * or reasons about tenancy; `AppPrincipal` only carries opaque `attributes`.
 */
val AppPrincipal.tenantId: TenantId
    get() = TenantId(requireAttribute("tenant"))
