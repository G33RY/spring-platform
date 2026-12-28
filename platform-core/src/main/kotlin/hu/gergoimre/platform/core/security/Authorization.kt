package hu.gergoimre.platform.core.security

/**
 * The only thing every module agrees on about authorization. No instances live here —
 * no module's permissions, no enum of everything, nothing that grows when a feature is
 * added. Each module declares and publishes its own catalogue as a typed enum
 * implementing this interface; platform-security's `PermissionRegistry` collects them.
 */
interface Permission {
    /** A stable authority string, e.g. `"billing:invoice:issue"` — stable once shipped. */
    val authority: String
}

/** Whether a caller is a person or a machine. Neither implies a fixed set of authorities. */
enum class PrincipalKind {
    HUMAN,
    SERVICE,
}
