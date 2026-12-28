package hu.gergoimre.platform.core.security

/**
 * What every authenticated request carries. Deliberately tenant-agnostic: there is no
 * `tenantId` field and never will be — a single-tenant app uses every other field as-is,
 * and a multi-tenant app carries its tenant through [attributes] instead of forking this
 * type. See `docs/tenancy.md` for the worked example
 * (`val AppPrincipal.tenantId get() = TenantId(attributes.getValue("tenant"))`, defined in
 * *application* code, never in this library).
 *
 * @property subject who this principal is — an opaque identifier (a user id, a service
 *   account name). platform-core never parses or looks it up.
 * @property kind whether the caller is a person or a machine.
 * @property authorities the flat set of authority strings this principal holds. Plain
 *   strings, not a typed [Permission]: this library must not know any module's
 *   permission types. Compare with [has].
 * @property attributes immutable, deployment-specific context. This library never reads
 *   it — it exists solely so a project can attach its own typed extension properties
 *   (tenant id, region, feature-flag cohort, ...) without a library change. Use
 *   [attribute] and [requireAttribute] rather than indexing the map directly.
 */
data class AppPrincipal(
    val subject: String,
    val kind: PrincipalKind,
    val authorities: Set<String> = emptySet(),
    val attributes: Map<String, String> = emptyMap(),
) {
    /** True if [permission]'s authority string is held by this principal. */
    fun has(permission: Permission): Boolean = permission.authority in authorities

    /** The value of a deployment-specific [attributes] entry, or `null` if absent. */
    fun attribute(key: String): String? = attributes[key]

    /**
     * The value of a deployment-specific [attributes] entry, or throws if absent.
     * Use for an attribute the deployment guarantees is always populated (e.g. a
     * multi-tenant app's `"tenant"` attribute) — a missing value there is a
     * configuration bug, not a normal absence.
     */
    fun requireAttribute(key: String): String =
        attributes[key] ?: throw NoSuchElementException("Missing required AppPrincipal attribute \"$key\"")

    /** Masked: [subject] and [attributes] values may be personally identifying — never log them verbatim. */
    override fun toString(): String {
        val maskedAttributes = attributes.keys
        return "AppPrincipal(subject=***, kind=$kind, authorities=$authorities, attributes=$maskedAttributes)"
    }
}
