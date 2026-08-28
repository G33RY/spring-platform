package com.g33ry.platform.security.authz

import com.g33ry.platform.core.security.Permission

/**
 * A module's contributed permission catalogue — one bean per module, collected by
 * [PermissionRegistry]. Each module publishes its own, e.g.
 * `@Bean fun billingPermissions() = PermissionSet(BillingPermission.entries)`.
 */
class PermissionSet(
    val permissions: Collection<Permission>,
)
