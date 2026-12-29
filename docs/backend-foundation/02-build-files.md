# 02. Build files

**Step 2 of 14.** This page sets up the Gradle settings, the version catalog, the convention plugins and the app build.

**`settings.gradle.kts`**

```kotlin
pluginManagement {
    includeBuild("build-logic")
    repositories { gradlePluginPortal(); mavenCentral() }
}

plugins { id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0" }

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "{{name}}"
include("app")
```

**`gradle.properties`**

```properties
org.gradle.caching=true
org.gradle.configuration-cache=true
org.gradle.parallel=true
org.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=512m -XX:+HeapDumpOnOutOfMemoryError
kotlin.daemon.jvmargs=-Xmx1536m
kotlin.code.style=official
```

**`gradle/gradle-daemon-jvm.properties`**

```properties
toolchainVersion=21
# The Gradle daemon runs on 21 (detekt 1.23 cannot parse a JDK 25 host version).
# Project code compiles and runs on the JDK 25 toolchain set in app.kotlin-conventions.
```

**`gradle/libs.versions.toml`**

```toml
[versions]
kotlin = "2.5.0"           # newer than the 2.4.x Boot 4.2.1 manages; kotlin-bom (app.kotlin-conventions) keeps kotlin-reflect in step
springBoot = "4.2.1"
springModulith = "2.2.0"   # the Modulith line built against Boot 4.2; Boot's BOM does not manage it
jooq = "3.21.10"           # = what Boot 4.2.1 manages; the codegen plugin needs it spelled out
flyway = "12.11.0"         # = what Boot 4.2.1 manages; the codegen classpath (§2) is outside the BOM
postgresql = "42.7.15"     # = what Boot 4.2.1 manages; jooqCodegen and codegenMigrate are outside the BOM
detekt = "1.23.8"
spotless = "8.12.0"
ktlint = "1.8.0"
kover = "0.9.11"
archunit = "1.5.1"
kotestAssertions = "6.3.0"
mockk = "1.14.13"
platform = "1.0.0"

[libraries]
kotlin-bom             = { module = "org.jetbrains.kotlin:kotlin-bom", version.ref = "kotlin" }
platform-bom           = { module = "hu.gergoimre.platform:platform-bom", version.ref = "platform" }
platform-core          = { module = "hu.gergoimre.platform:platform-core" }            # version from platform-bom
platform-web           = { module = "hu.gergoimre.platform:platform-web" }
platform-security      = { module = "hu.gergoimre.platform:platform-security" }
platform-observability = { module = "hu.gergoimre.platform:platform-observability" }
modulith-bom      = { module = "org.springframework.modulith:spring-modulith-bom", version.ref = "springModulith" }
modulith-starter  = { module = "org.springframework.modulith:spring-modulith-starter-core" }
modulith-jdbc     = { module = "org.springframework.modulith:spring-modulith-starter-jdbc" }
modulith-test     = { module = "org.springframework.modulith:spring-modulith-starter-test" }
archunit          = { module = "com.tngtech.archunit:archunit-junit5", version.ref = "archunit" }
kotest-assertions = { module = "io.kotest:kotest-assertions-core", version.ref = "kotestAssertions" }
mockk             = { module = "io.mockk:mockk", version.ref = "mockk" }
postgresql        = { module = "org.postgresql:postgresql", version.ref = "postgresql" }
flyway-core        = { module = "org.flywaydb:flyway-core", version.ref = "flyway" }
flyway-command-mcp = { module = "org.flywaydb:flyway-command-mcp", version.ref = "flyway" }
flyway-postgres    = { module = "org.flywaydb:flyway-database-postgresql", version.ref = "flyway" }
flyway-commandline = { module = "org.flywaydb:flyway-commandline", version.ref = "flyway" }

[plugins]
kotlin-jvm     = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }
kotlin-spring  = { id = "org.jetbrains.kotlin.plugin.spring", version.ref = "kotlin" }
spring-boot    = { id = "org.springframework.boot", version.ref = "springBoot" }
jooq-codegen   = { id = "org.jooq.jooq-codegen-gradle", version.ref = "jooq" }
detekt         = { id = "io.gitlab.arturbosch.detekt", version.ref = "detekt" }
spotless       = { id = "com.diffplug.spotless", version.ref = "spotless" }
kover          = { id = "org.jetbrains.kotlinx.kover", version.ref = "kover" }
```

> [!IMPORTANT]
> **Versions** — Boot, Kotlin, Jackson, Testcontainers, detekt, Spotless, ktlint, ArchUnit and MockK are the versions spring-platform 1.0.0 itself is built and tested with; Modulith, jOOQ, Flyway and the PostgreSQL driver are the latest patch of the line Boot 4.2.1 is built against. Pin the latest patch of each minor.
>
> Keep jOOQ, Flyway and the PostgreSQL driver equal to what Boot manages, since the runtime gets Boot's and only the build-time codegen uses these numbers. Do not move Spring Boot off 4.2 while spring-platform is 1.0.x, and keep Spring Modulith on the line built for that Boot.

**`build-logic/settings.gradle.kts · build-logic/build.gradle.kts`**

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories { gradlePluginPortal(); mavenCentral() }
    versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } }
}
rootProject.name = "build-logic"

// build.gradle.kts
plugins { `kotlin-dsl` }
dependencies {
    implementation(plugin(libs.plugins.kotlin.jvm))
    implementation(plugin(libs.plugins.kotlin.spring))
    implementation(plugin(libs.plugins.spring.boot))
    implementation(plugin(libs.plugins.detekt))
    implementation(plugin(libs.plugins.spotless))
    implementation(plugin(libs.plugins.kover))
}
fun plugin(p: Provider<PluginDependency>) = p.map { "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version}" }
```

**`build-logic/src/main/kotlin/app.kotlin-conventions.gradle.kts`**

```kotlin
plugins { id("org.jetbrains.kotlin.jvm") }

val libs = the<VersionCatalogsExtension>().named("libs")
kotlin {
    jvmToolchain(25)
    compilerOptions {
        allWarningsAsErrors = true
        freeCompilerArgs.add("-Xjsr305=strict")   // Kotlin 2.5 already targets param and property with @field-less annotations
    }
}
dependencies {
    // Boot 4.2.1 manages kotlin-reflect at its own (older) Kotlin version; the BOM keeps it equal to kotlin-stdlib.
    "implementation"(platform(libs.findLibrary("kotlin-bom").get()))
}
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxHeapSize = "1g"
    systemProperty("junit.jupiter.execution.parallel.enabled", "false")
}
```

**`build-logic/src/main/kotlin/app.spring-conventions.gradle.kts`**

```kotlin
plugins {
    id("app.kotlin-conventions")
    id("org.jetbrains.kotlin.plugin.spring")
    id("org.springframework.boot")
}
val libs = the<VersionCatalogsExtension>().named("libs")
dependencies {
    // Gradle-native BOM import. Do NOT apply io.spring.dependency-management: it leaks
    // constraints into Kotlin's incremental-compile classpath and breaks the build.
    "implementation"(platform("org.springframework.boot:spring-boot-dependencies:${libs.findVersion("springBoot").get()}"))
    "implementation"(platform(libs.findLibrary("modulith-bom").get()))
}
tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") { archiveFileName = "app.jar" }
```

**`build-logic/src/main/kotlin/app.quality-conventions.gradle.kts`**

```kotlin
plugins {
    id("io.gitlab.arturbosch.detekt")
    id("com.diffplug.spotless")
    id("org.jetbrains.kotlinx.kover")
}
val libs = the<VersionCatalogsExtension>().named("libs")
val ktlintVersion = libs.findVersion("ktlint").get().requiredVersion

detekt {
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
    autoCorrect = false
}
// No detekt-formatting: spotless/ktlint owns formatting; a second ktlint inside detekt disagrees with it.
tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "21"               // detekt 1.23 does not know JVM target 25; this only sets the stdlib API level it resolves against
    exclude("**/generated/**")     // jOOQ output is a source root; exclude it from ALL rules, not just one
}
tasks.withType<io.gitlab.arturbosch.detekt.DetektCreateBaselineTask>().configureEach { jvmTarget = "21" }
// ForbiddenMethodCall needs type resolution: wire detektMain/detektTest into check, not plain detekt.
tasks.named("check") { dependsOn("detektMain", "detektTest") }

spotless {
    kotlin { target("src/**/*.kt"); ktlint(ktlintVersion); targetExclude("**/generated/**") }
    kotlinGradle { ktlint(ktlintVersion) }
}
kover {
    reports {
        filters { excludes { packages("*.generated.*"); annotatedBy("*Generated*", "*SpringBootApplication*") } }
        verify { rule { minBound(80) } }   // raise, never lower; see §10
    }
}
```

**`build.gradle.kts (root)`**

```kotlin
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.jooq.codegen) apply false
}
allprojects { group = "{{pkg}}"; version = "0.0.1-SNAPSHOT" }
```

**`app/build.gradle.kts`**

```kotlin
import org.jooq.meta.jaxb.Logging

plugins {
    id("app.spring-conventions")
    id("app.quality-conventions")
    alias(libs.plugins.jooq.codegen)
}

dependencies {
    // Boot 4 ships one starter per technology: each brings its own auto-configuration module.
    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jooq")         // DataSource, transactions, the DSLContext bean
    implementation("org.springframework.boot:spring-boot-starter-flyway")       // the app's own migrations (§4)
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-aspectj")      // platform-observability's ObservedAspect needs AspectJ
    implementation("org.springframework.boot:spring-boot-starter-opentelemetry")// tracing bridge + OTLP exporter
    implementation("tools.jackson.module:jackson-module-kotlin")                // Jackson 3
    implementation("io.micrometer:micrometer-registry-prometheus")

    implementation(platform(libs.platform.bom))      // one version for every spring-platform module
    implementation(libs.platform.core)
    implementation(libs.platform.web)
    implementation(libs.platform.security)
    implementation(libs.platform.observability)

    implementation(libs.modulith.starter)
    implementation(libs.modulith.jdbc)           // event publication registry (§7)
    implementation("org.jooq:jooq-kotlin")       // version from Boot's jOOQ BOM
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")

    jooqCodegen(libs.postgresql)

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")   // MockMvcTester, @AutoConfigureMockMvc
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-postgresql")              // Testcontainers 2 artifact name
    testImplementation(libs.modulith.test)
    testImplementation(platform(libs.platform.bom))
    testImplementation(testFixtures(libs.platform.observability))   // MutableClock
    testImplementation(testFixtures(libs.platform.security))        // PlatformSecurityArchRules
    testImplementation(libs.archunit); testImplementation(libs.kotest.assertions); testImplementation(libs.mockk)
}

// ---- jOOQ codegen against a throwaway Postgres (build-time; nothing generated is committed) ----
// Library schemas come straight from the library jars on a dedicated classpath - never copied.
// Each library runs under its own history table exactly as it does at runtime, then the app's own
// migrations run. (The Flyway Gradle plugin cannot load its Postgres support here; the command-line
// entry point on an explicit classpath can.)
val codegenPort = System.getenv("CODEGEN_PG_PORT") ?: "5433"
val codegenDb = "jdbc:postgresql://localhost:$codegenPort/codegen"
val codegenMigrate: Configuration by configurations.creating {
    exclude(group = "org.slf4j", module = "slf4j-nop")   // otherwise it wins over logback and Flyway's errors are silent
}
dependencies {
    // Its POM also pulls every other database's Flyway support, some at versions not on Maven Central:
    // drop all of Flyway's own modules from it and add back the ones the entry point and Postgres need.
    codegenMigrate(libs.flyway.commandline) { exclude(group = "org.flywaydb") }
    codegenMigrate(libs.flyway.core); codegenMigrate(libs.flyway.command.mcp)
    codegenMigrate(libs.flyway.postgres); codegenMigrate(libs.postgresql)
    codegenMigrate(platform(libs.platform.bom))   // this configuration resolves outside implementation
    codegenMigrate(libs.platform.web); codegenMigrate(libs.platform.security)
}
val schemaOwners = listOf(   // (history table, location) - same pairs the libraries use at runtime
    "platform_web_schema_history" to "classpath:platform/web/schema",
    "platform_security_schema_history" to "classpath:platform/security/schema",
    "flyway_schema_history" to "filesystem:src/main/resources/db/migration",
)
val resetCodegenDb by tasks.registering(Exec::class) {
    environment("PGPASSWORD", "codegen")
    commandLine("psql", "-h", "localhost", "-p", codegenPort, "-U", "codegen", "-d", "codegen", "-q",
        "-c", "DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
}
// One JavaExec per schema owner, run in the list's order (Gradle 9 has no Project.javaexec).
schemaOwners.forEachIndexed { index, (table, location) ->
    tasks.register<JavaExec>("codegenMigrate$index") {
        dependsOn(if (index == 0) resetCodegenDb.name else "codegenMigrate${index - 1}")
        inputs.dir("src/main/resources/db/migration")
        classpath = codegenMigrate; mainClass = "org.flywaydb.commandline.Main"
        args("-url=$codegenDb", "-user=codegen", "-password=codegen", "-table=$table", "-locations=$location",
             "-baselineOnMigrate=true", "-baselineVersion=0", "migrate")
    }
}
val applyCodegenMigrations by tasks.registering { dependsOn("codegenMigrate${schemaOwners.lastIndex}") }
jooq {
    configuration {
        logging = Logging.WARN
        jdbc { driver = "org.postgresql.Driver"; url = codegenDb; user = "codegen"; password = "codegen" }
        generator {
            name = "org.jooq.codegen.KotlinGenerator"
            database {
                name = "org.jooq.meta.postgres.PostgresDatabase"
                inputSchema = "public"
                excludes = "flyway_schema_history|platform_web_schema_history|platform_security_schema_history"
            }
            generate { isKotlinNotNullRecordAttributes = true; isKotlinNotNullPojoAttributes = true; isDeprecated = false }
            target { packageName = "{{pkg}}.platform.generated.jooq"; directory = "build/generated-src/jooq" }
        }
    }
}
tasks.named("jooqCodegen") { dependsOn(applyCodegenMigrations); inputs.dir("src/main/resources/db/migration") }
sourceSets.main { kotlin.srcDir("build/generated-src/jooq") }
tasks.compileKotlin { dependsOn("jooqCodegen") }
tasks.test { workingDir = rootProject.projectDir }   // GateAlignmentTest reads config/detekt/detekt.yml
```

> [!NOTE]
> **Codegen database** — `compose.yaml` ([§11](11-run-locally.md)) runs a second Postgres on port 5433 named `codegen` for this; `psql` is needed only for the schema reset. The generated sources are never committed. `-baselineVersion=0` keeps the fresh codegen database from baselining past any real migration.

**`config/detekt/detekt.yml`**

```yaml
build:
  maxIssues: 0
style:
  ForbiddenMethodCall:
    active: true
    methods:
      - reason: "inject java.time.Clock"
        value: "java.time.Instant.now()"
      - { reason: "inject java.time.Clock", value: "java.time.LocalDate.now()" }
      - { reason: "inject java.time.Clock", value: "java.time.LocalDateTime.now()" }
      - { reason: "inject java.time.Clock", value: "java.time.OffsetDateTime.now()" }
      - { reason: "inject java.time.Clock", value: "java.time.ZonedDateTime.now()" }
      - { reason: "inject java.time.Clock", value: "java.lang.System.currentTimeMillis()" }
      - { reason: "inject java.time.Clock", value: "java.time.Clock.systemUTC()" }
      - { reason: "inject java.time.Clock", value: "java.time.Clock.systemDefaultZone()" }
      - { reason: "recurring work is a ScheduledJob (§8)", value: "java.lang.Thread.sleep(kotlin.Long)" }
    excludes: ["**/test/**"]
  MaxLineLength: { maxLineLength: 140 }
  ReturnCount: { max: 4 }
  MagicNumber: { ignorePropertyDeclaration: true, ignoreCompanionObjectPropertyDeclaration: true, ignoreEnums: true }   # ignoreEnums: HTTP status literals in <Module>Error
complexity:
  LongParameterList: { functionThreshold: 8, constructorThreshold: 10 }
  TooManyFunctions: { thresholdInClasses: 20 }
naming:
  FunctionNaming: { excludes: ["**/test/**"] }   # backtick test names
```

## Next steps

- [03. Configuration](03-configuration.md): `application.yml` and its local and test profiles.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Build your first endpoint](../getting-started.md): the same dependencies in the smallest possible app.
