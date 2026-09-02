plugins {
    id("platform.kotlin-common-conventions")
    id("platform.quality-conventions")
    id("platform.spring-conventions")
    id("platform.publishing-conventions")
}

description = "Web-layer wiring for spring-platform: Problems (RFC 9457), the framework " +
    "exception handler, Jackson defaults, the AppPrincipal argument resolver, the " +
    "Idempotency-Key filter, and an ETag/If-Match helper."

dependencies {
    api(project(":platform-core"))
    api(libs.spring.boot.autoconfigure)
    // Boot 4 split DataSourceAutoConfiguration/JdbcTemplateAutoConfiguration and
    // FlywayAutoConfiguration out of spring-boot-autoconfigure into their own artifacts;
    // same api scope as spring-boot-autoconfigure itself, since these classes were
    // previously always present via that dependency regardless of what a consumer added.
    api(libs.spring.boot.jdbc.autoconfigure)
    api(libs.spring.boot.flyway.autoconfigure)
    api(libs.spring.boot.starter.web)
    implementation(libs.spring.security.core)
    implementation(libs.spring.jdbc)
    implementation(libs.jackson.databind)
    implementation(libs.jackson.module.kotlin)
    implementation(libs.jackson.datatype.jsr310)
    implementation(libs.slf4j.api)
    // api, not compileOnly: Problems's public constructor takes ObjectProvider<Tracer>,
    // and Spring's bean-type-deduction reflection for the `problems()` @Bean method
    // needs the Tracer class loadable on ANY consumer's classpath - platform-security's
    // own tests failed to boot a context importing PlatformWebAutoConfiguration until
    // this was api-scoped. Still just the lightweight micrometer-tracing API jar, not
    // an actual exporter/bridge - a consumer adds micrometer-tracing-bridge-otel itself.
    api(libs.micrometer.tracing)
    compileOnly(libs.jakarta.validation.api)
    // Optional: PlatformWebSchemaAutoConfiguration is @ConditionalOnClass(Flyway::class),
    // so a consumer without flyway-core on the classpath is completely untouched.
    compileOnly(libs.flyway.core)
    compileOnly(libs.flyway.postgresql)

    testImplementation(project(":platform-core"))
    testImplementation(testFixtures(project(":platform-observability")))
    testImplementation(project(":platform-observability"))
    testImplementation(libs.spring.boot.starter.test)
    testImplementation(libs.spring.boot.starter.validation)
    testImplementation(libs.spring.security.core)
    testImplementation(libs.spring.security.test)
    testImplementation(libs.archunit.junit5)
    testImplementation(libs.micrometer.tracing)
    testImplementation(libs.postgresql)
    testImplementation(libs.flyway.core)
    testImplementation(libs.flyway.postgresql)
    // DataSourceAutoConfiguration's PooledDataSourceCondition needs a connection-pool
    // implementation on the classpath to create a DataSource from spring.datasource.*
    // properties - platform-web itself depends on plain spring-jdbc (not
    // spring-boot-starter-jdbc, which would pull this in transitively).
    testImplementation(libs.hikaricp)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.postgresql)
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.spring.boot.testcontainers)
}
