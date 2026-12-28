plugins {
    id("platform.kotlin-common-conventions")
    id("platform.quality-conventions")
    id("platform.spring-conventions")
    id("org.springframework.boot") // version from build-logic (the catalog's springBoot)
}

description = "Example Spring Boot app proving the multi-tenant shape: a TenantId and " +
    "AppPrincipal.tenantId defined entirely in app code. Not published."

dependencies {
    implementation(project(":platform-core"))
    implementation(project(":platform-web"))
    implementation(project(":platform-security"))
    implementation(project(":platform-observability"))
    implementation(libs.spring.boot.starter.web)
    implementation(libs.spring.boot.starter.actuator)
    implementation(libs.spring.boot.starter.jdbc)
    implementation(libs.flyway.core)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)

    testImplementation(testFixtures(project(":platform-observability")))
    testImplementation(testFixtures(project(":platform-security")))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.resttestclient)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
}

// Local runs use the local profile (local edge, application-local.yml); a packaged jar sets
// no profile, so a deployment must configure its own edge.
tasks.bootRun {
    systemProperty("spring.profiles.active", "local")
}
