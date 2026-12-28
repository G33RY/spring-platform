package hu.gergoimre.platform.security.schema

/** Values for `platform.security.schema.management`: what happens to platform-security's own schema at boot. */
enum class SchemaManagement {
    /** No schema check or migration runs at all. */
    NONE,

    /**
     * Runs `Flyway.validate()` and fails boot, naming the property, if any migration is
     * pending. The default - safe for normal application boot.
     */
    VALIDATE,

    /** Runs pending migrations. Intended for a migrate-as-job step, not normal application boot. */
    MIGRATE,
}
