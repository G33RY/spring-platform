plugins {
    id("platform.kotlin-common-conventions")
    id("platform.quality-conventions")
    id("platform.spring-conventions")
    id("platform.publishing-conventions")
    `java-test-fixtures`
}

description = "The security edge for spring-platform: @HasAuthority, PermissionRegistry, " +
    "the one API + management filter chains, ClaimsPrincipalConverter, and the " +
    "Cloudflare Access / OIDC / local-dev edges."

dependencies {
    api(project(":platform-core"))
    implementation(project(":platform-web"))
    api(libs.spring.boot.autoconfigure)
    // Boot 4 split these out of spring-boot-autoconfigure; see platform-web's build.gradle.kts.
    api(libs.spring.boot.jdbc.autoconfigure)
    api(libs.spring.boot.flyway.autoconfigure)
    api(libs.spring.boot.starter.security)
    api(libs.spring.boot.starter.oauth2.resource.server)
    implementation(libs.spring.boot.actuator)
    implementation(libs.spring.boot.actuator.autoconfigure)
    implementation(libs.spring.boot.health)
    // EndpointRequest moved here from spring-boot-actuator-autoconfigure in Boot 4.
    implementation(libs.spring.boot.security.autoconfigure)
    implementation(libs.spring.jdbc)
    implementation(libs.jackson.databind)
    implementation(libs.nimbus.jose.jwt)
    implementation(libs.slf4j.api)
    compileOnly(libs.jakarta.servlet.api)
    // Optional: PlatformSecuritySchemaAutoConfiguration is @ConditionalOnClass(Flyway::class),
    // so a consumer without flyway-core on the classpath is completely untouched.
    compileOnly(libs.flyway.core)
    compileOnly(libs.flyway.postgresql)

    testFixturesApi(libs.archunit.junit5)

    testImplementation(project(":platform-web"))
    testImplementation(testFixtures(project(":platform-observability")))
    testImplementation(project(":platform-observability"))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.webmvc.test)
    testImplementation(libs.spring.boot.actuator)
    testImplementation(libs.spring.boot.actuator.autoconfigure)
    testImplementation(libs.spring.boot.health)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.jakarta.servlet.api)
    testImplementation(libs.archunit.junit5)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.postgresql)
    testImplementation(libs.spring.boot.testcontainers)
    testImplementation(libs.flyway.core)
    testImplementation(libs.flyway.postgresql)
    // DataSourceAutoConfiguration's PooledDataSourceCondition needs a connection-pool
    // implementation on the classpath to create a DataSource from spring.datasource.*
    // properties - see platform-web's build.gradle.kts for the same note.
    testImplementation(libs.hikaricp)
}
