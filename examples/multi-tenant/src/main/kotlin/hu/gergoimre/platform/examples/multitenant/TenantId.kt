package hu.gergoimre.platform.examples.multitenant

/**
 * This app's own tenant identifier — spring-platform has no tenant concept at all.
 * See `AppPrincipal.tenantId` in `AppPrincipalTenant.kt` for how a verified
 * principal's tenant is derived from it.
 */
@JvmInline
value class TenantId(
    val value: String,
)
