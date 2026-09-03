plugins {
    id("platform.kotlin-common-conventions")
    id("platform.quality-conventions")
    id("platform.spring-conventions")
    id("platform.publishing-conventions")
    `java-test-fixtures`
}

description = "Observability wiring for spring-platform: the Clock bean, common metric " +
    "tags, HTTP SLO histogram buckets, ObservedAspect, and the request-context MDC filter."

dependencies {
    api(project(":platform-core"))
    api(libs.spring.boot.autoconfigure)
    api(libs.micrometer.core)
    api(libs.micrometer.observation)
    implementation(libs.spring.boot.actuator)
    implementation(libs.spring.boot.actuator.autoconfigure)
    implementation(libs.spring.boot.health)
    implementation(libs.spring.security.core)
    implementation(libs.spring.web)
    implementation(libs.slf4j.api)
    compileOnly(libs.jakarta.servlet.api)
    compileOnly(libs.aspectjweaver)
    compileOnly(libs.micrometer.tracing)

    testFixturesImplementation(project(":platform-core"))

    testImplementation(project(":platform-core"))
    testImplementation(testFixtures(project(":platform-observability")))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.actuator)
    testImplementation(libs.spring.boot.actuator.autoconfigure)
    testImplementation(libs.spring.boot.health)
    testImplementation(libs.spring.security.core)
    testImplementation(libs.jakarta.servlet.api)
    testImplementation(libs.aspectjweaver)
    testImplementation(libs.micrometer.tracing)
    testImplementation(libs.micrometer.observation)
    testImplementation(libs.archunit.junit5)
}
