import org.springframework.boot.gradle.plugin.SpringBootPlugin

plugins {
    kotlin("jvm") version "2.5.0"
    kotlin("plugin.spring") version "2.5.0"
    id("org.springframework.boot") version "4.2.1"
}

kotlin {
    // Java 21 is the oldest JDK spring-platform supports.
    jvmToolchain(21)
}

val platformVersion = providers.gradleProperty("platformVersion").get()

dependencies {
    implementation(platform(SpringBootPlugin.BOM_COORDINATES))
    // One version for every spring-platform module.
    implementation(platform("hu.gergoimre.platform:platform-bom:$platformVersion"))
    implementation("hu.gergoimre.platform:platform-core")
    implementation("hu.gergoimre.platform:platform-web")
    implementation("hu.gergoimre.platform:platform-security")
    implementation("hu.gergoimre.platform:platform-observability")

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-aspectj") // @Observed
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    testImplementation(platform("hu.gergoimre.platform:platform-bom:$platformVersion"))
    testImplementation(testFixtures("hu.gergoimre.platform:platform-observability")) // MutableClock
    testImplementation(testFixtures("hu.gergoimre.platform:platform-security")) // PlatformSecurityArchRules
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

springBoot {
    mainClass.set("hu.gergoimre.platform.examples.invoicing.InvoicingApplicationKt")
}

tasks.test {
    useJUnitPlatform()
}

// Local runs use the local profile (local edge, application-local.yml); a packaged jar sets
// no profile, so a deployment must configure its own edge.
tasks.bootRun {
    systemProperty("spring.profiles.active", "local")
}
