package hu.gergoimre.platform.examples.invoicing

import hu.gergoimre.platform.core.security.Permission
import hu.gergoimre.platform.security.authz.PermissionSet
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Every authority this service checks. PermissionRegistry refuses to start the app if an
 * `@HasAuthority` value or a `role_permissions` row names an authority missing here.
 */
enum class InvoicePermission(
    override val authority: String,
) : Permission {
    READ("invoicing:invoices:read"),
    ISSUE("invoicing:invoices:issue"),
    PAY("invoicing:invoices:pay"),
}

@Configuration
class InvoicePermissionsConfiguration {
    @Bean
    fun invoicePermissions(): PermissionSet = PermissionSet(InvoicePermission.entries)
}
