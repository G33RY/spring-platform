plugins {
    id("platform.kotlin-common-conventions")
    id("platform.quality-conventions")
    id("platform.publishing-conventions")
}

description = "Tenant-agnostic core types for spring-platform: the error contract, " +
    "AppPrincipal, Money, keyset Cursor, DomainEvent, and id helpers. No Spring dependency."

dependencies {
    implementation(libs.jackson.annotations)

    testImplementation(libs.archunit.junit5)
    testImplementation(libs.snakeyaml)
}
