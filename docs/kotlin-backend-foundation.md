# Kotlin Backend Foundation
Everything needed to generate a new Kotlin / Spring Boot backend on top of **spring-platform**. Every file below is created exactly as shown, with the placeholders in §0 substituted. Nothing here is optional unless it says so.
**Stack:** Kotlin 2.5.0 · Spring Boot 4.2.1 · Jackson 3.1 (Boot-managed) · JDK 25 toolchain · Gradle 9.9.4 · PostgreSQL 18 · jOOQ 3.21 · Flyway 12 (Boot-managed) · Spring Modulith 2.2 · spring-platform 0.10.0

## 00. Inputs and rules

Collect these before generating anything. They are the only variables in this guide.

| Placeholder | Meaning | Example |
|---|---|---|
| `{{name}}` | artifact and repo name, kebab-case | `acme-backend` |
| `{{pkg}}` | root package | `com.acme.backend` |
| `{{App}}` | application class prefix, PascalCase | `Acme` |
| `{{prefix}}` | authority prefix, short lowercase | `acme` |
| `{{modules}}` | domain module list, each with its entities and operations | `account, billing` |
| `{{edge}}` | `cloudflare` \| `oidc` \| `composite` — production authentication edge (`local` is always used for local/test) | `cloudflare` |
| `{{tenancy}}` | `single` \| `multi` — `multi` adds §12 | `single` |
| `{{ghOwner}}` | GitHub owner of the generated repo | `G33RY` |

### Rules the generated code must follow

- Types that the libraries provide are **imported, never redeclared**: `ErrorType`, `PlatformException`, `Permission`, `AppPrincipal`, `PrincipalKind`, `PermissionSet`, `HasAuthority`, `RequiresIdempotencyKey`, `Problems`, `ETagSupport`, `Money`, `CurrencyCode`, `CursorCodec`, `DomainEvent`, the `Clock` bean, `MutableClock`.
- No `Instant.now()`, `LocalDate.now()`, `System.currentTimeMillis()`, `Clock.systemUTC()` in `src/main`. Time comes from the injected `java.time.Clock` (provided by `platform-observability`, zone from `platform.clock.zone`). Enforced by detekt and ArchUnit (§2, §9).
- No `@PreAuthorize`/`@PostAuthorize` outside the library; every non-public endpoint carries `@HasAuthority("<authority>")` and every authority string is in a module's permission enum. Enforced at boot by `PermissionRegistry` and by ArchUnit.
- Every mutating `POST` that creates something carries `@RequiresIdempotencyKey`.
- Modules talk through `api/` and events only; `internal/` is closed. Enforced by Spring Modulith. Cross-module events go through Modulith's JDBC event publication registry (§7).
- SQL lives only in `*Repository.kt` classes (`internal/` in a module, `platform/` for shared wiring) via jOOQ generated code; no string SQL in services or controllers.
- Background work is a `ScheduledJob` run by the project's `JobRunner` (§8): Spring scheduling underneath, at most one run at a time across instances, every run recorded in the `job_run` table, time-limited, idempotent, and alerting on failure. Work that must be retried is a database row with a state, an attempt count and a next-attempt timestamp, which a job picks up (§8). Never `@Scheduled`, `@Async`, or a hand-rolled thread outside `platform/jobs`.
- Every job is its own class; the module's `@Configuration` only instantiates it (§8).

## 01. Repository layout

Generate exactly this tree. *Italic* entries repeat per domain module.

```text
{{name}}/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/
│   ├── libs.versions.toml
│   ├── gradle-daemon-jvm.properties
│   └── wrapper/
├── build-logic/                          convention plugins (§2)
│   ├── settings.gradle.kts
│   ├── build.gradle.kts
│   └── src/main/kotlin/
│       ├── app.kotlin-conventions.gradle.kts
│       ├── app.spring-conventions.gradle.kts
│       └── app.quality-conventions.gradle.kts
├── config/detekt/detekt.yml
├── compose.yaml                          local Postgres (§11)
├── Taskfile.yml
├── Dockerfile
├── .github/workflows/ci.yml
├── .github/dependabot.yml
├── .gitleaks.toml
└── app/
    ├── build.gradle.kts
    └── src/
        ├── main/kotlin/{{pkg}}/
        │   ├── {{App}}Application.kt
        │   ├── platform/                 shared kernel, an OPEN module: wiring the libraries ask for (§5), jobs, generated jOOQ code
        │   │   ├── ModuleMetadata.kt
        │   │   ├── Ids.kt
        │   │   ├── security/JdbcPrincipalDirectory.kt
        │   │   ├── security/DevTokenController.kt
        │   │   ├── security/LocalUsersRunner.kt
        │   │   ├── web/PagingConfiguration.kt
        │   │   ├── jobs/                 ScheduledJob, JobRunner, JobRunRepository, JobScheduler, RetryPolicy, RetryAlerts (§8)
        │   │   ├── mail/                 Mailer port, LoggingMailer for local/test (§8)
        │   │   └── events/               publication resubmission and cold storage jobs (§7)
        │   └── <module>/                 one per {{modules}} (§6)
        │       ├── ModuleMetadata.kt     the module's declaration (Kotlin has no package-info.java)
        │       ├── api/                  Api interface, its DTOs, <Module>Error.kt (errors are part of the contract), ModuleMetadata.kt
        │       ├── <Module>Permission.kt    the permission enum and its PermissionSet bean
        │       ├── web/                  controllers, request/response DTOs
        │       ├── internal/             services, repositories, jobs
        │       └── events/               DomainEvents published by this module, ModuleMetadata.kt
        ├── main/resources/
        │   ├── application.yml
        │   ├── application-local.yml
        │   └── db/migration/             §4
        └── test/kotlin/{{pkg}}/
            ├── IntegrationTest.kt        base class (§9)
            ├── ArchitectureTest.kt
            ├── ModularityTest.kt
            ├── GateAlignmentTest.kt
            └── <module>/...
```

## 02. Build files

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
        maven {
            url = uri("https://maven.pkg.github.com/G33RY/spring-platform")
            credentials {
                username = providers.gradleProperty("gpr.user").getOrElse(System.getenv("GITHUB_ACTOR") ?: "")
                password = providers.gradleProperty("gpr.token").getOrElse(System.getenv("GITHUB_TOKEN") ?: "")
            }
        }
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
platform = "0.10.0"

[libraries]
kotlin-bom             = { module = "org.jetbrains.kotlin:kotlin-bom", version.ref = "kotlin" }
platform-core          = { module = "hu.gergoimre.platform:platform-core",          version.ref = "platform" }
platform-web           = { module = "hu.gergoimre.platform:platform-web",           version.ref = "platform" }
platform-security      = { module = "hu.gergoimre.platform:platform-security",      version.ref = "platform" }
platform-observability = { module = "hu.gergoimre.platform:platform-observability", version.ref = "platform" }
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

> **Versions** — Boot, Kotlin, Jackson, Testcontainers, detekt, Spotless, ktlint, ArchUnit and MockK are the versions spring-platform 0.10.0 itself is built and tested with; Modulith, jOOQ, Flyway and the PostgreSQL driver are the latest patch of the line Boot 4.2.1 is built against. Pin the latest patch of each minor. Keep jOOQ, Flyway and the PostgreSQL driver equal to what Boot manages, since the runtime gets Boot's and only the build-time codegen uses these numbers. Do not move Spring Boot off 4.2 while spring-platform is 0.10.x, and keep Spring Modulith on the line built for that Boot.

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

> **Codegen database** — `compose.yaml` (§11) runs a second Postgres on port 5433 named `codegen` for this; `psql` is needed only for the schema reset. The generated sources are never committed. `-baselineVersion=0` keeps the fresh codegen database from baselining past any real migration.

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

## 03. Configuration

**`app/src/main/resources/application.yml`**

```yaml
spring:
  application.name: {{name}}
  main.banner-mode: off
  datasource:
    url: ${DB_URL}
    username: ${DB_USER}          # runtime role: app_rw (§4) — never the migration owner
    password: ${DB_PASSWORD}
    hikari: { maximum-pool-size: 10, connection-timeout: 5000 }   # a running job holds one extra connection for its lock (§8)
  flyway:
    enabled: true                 # validates only; migrate runs as a job (§4)
    validate-on-migrate: true
    baseline-on-migrate: true     # the libraries' tables exist before the app's first migration; baseline is version 1, below every timestamped app version
    baseline-version: 1
    locations: classpath:db/migration
  modulith:
    events:
      completion-mode: archive
      republish-outstanding-events-on-restart: false   # unsafe with several instances; the staleness monitor and §7's resubmission job recover instead
      staleness: { published: 5m, processing: 15m, resubmitted: 5m }   # a publication stuck this long is marked FAILED
      resubmission.abandon-after-attempts: 10                          # then ABANDONED, and §7's alert fires
  threads.virtual.enabled: true
  task.scheduling.shutdown: { await-termination: true, await-termination-period: 30s }
  web.error.include-stacktrace: never
  # Do not set spring.mvc.problemdetails.enabled: platform-web's FrameworkExceptionHandler renders every error.

server:
  shutdown: graceful
  request.header.forwarded.strategy: web-server   # trust X-Forwarded-* from the proxy in front (Boot 4.2: web-server | framework | none)

platform:
  environment: ${APP_ENV:prod}
  clock.zone: UTC                 # zone of the Clock bean and of every job cron (§8), e.g. Europe/Budapest
  security:
    edge: {{edge}}
    management.permitted-endpoints: [health, info, prometheus]   # port 8081 is network-restricted
    schema.management: validate
    # block style on purpose: a ${...} placeholder inside a { } flow mapping fails to parse
    access:
      team-domain: ${CF_ACCESS_TEAM_DOMAIN}
      aud-tag: ${CF_ACCESS_AUD}
    cors:
      allowed-origins: ${CORS_ORIGINS}
      allow-credentials: true
    # csrf.same-origin is on by default for cloudflare/composite: a browser's unsafe-method
    # request from another site is refused with 403 request.cross_site_rejected.
  web:
    idempotency:
      enabled: true
      ttl: 24h
      purge: { enabled: true, retention: 7d, interval: 1h }   # platform-web deletes expired idempotency keys itself
    schema.management: validate   # libraries own their schema; migrate only in the migrate job (§4)

management:
  server.port: 8081
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health: { probes.enabled: true, show-details: never }
  tracing.sampling.probability: 1.0        # tail sampling happens in the collector
  opentelemetry.tracing.export.otlp.endpoint: ${OTEL_EXPORTER_OTLP_TRACES_ENDPOINT}   # switch export off with management.tracing.export.enabled=false, never with an empty endpoint
  metrics.tags.application: {{name}}

logging:
  structured.format.console: ecs
  level:
    root: INFO
    {{pkg}}: INFO
```

For `{{edge}} = oidc`, replace `access` with `spring.security.oauth2.resourceserver.jwt.issuer-uri`; for `composite`, add `platform.security.google.audiences` (see spring-platform's configuration reference). An application that also serves a browser front end narrows the API chain with `platform.security.api.path-patterns` and declares its own chain for the rest (spring-platform's authorization guide).

**`app/src/main/resources/application-local.yml`**

```yaml
spring:
  datasource: { url: jdbc:postgresql://localhost:5432/{{name}}, username: app_owner, password: app_owner }
  flyway.enabled: true            # local: migrate at boot with the owner role
platform:
  environment: local
  web.schema.management: migrate
  security.schema.management: migrate
  security:
    edge: local
    access: { team-domain: local.cloudflareaccess.com, aud-tag: local }   # unused by the local edge; fills the base file's placeholders
    cors.allowed-origins: ["http://localhost:5173"]
    api.public-paths: ["/dev/token/**"]   # DevTokenController (§5); local profile only
app:
  paging.cursor-key: bG9jYWwtY3Vyc29yLWtleS1sb2NhbC1jdXJzb3Ita2V5LTEyMzQ=   # local only; real environments inject their own
management:
  tracing.export.enabled: false    # no collector locally
  opentelemetry.tracing.export.otlp.endpoint: http://localhost:4318/v1/traces   # unused: export is off
  otlp.metrics.export.enabled: false   # else the OTLP registry logs a failed push to localhost:4318 every minute
  endpoints.web.exposure.include: "*"
logging:
  structured.format.console: ""    # human-readable locally
  level: { {{pkg}}: DEBUG, com.g33ry: DEBUG }
```

**`app/src/test/resources/application-test.yml — loaded by the test base class's `@ActiveProfiles("test")``**

```yaml
spring.datasource:
  url: jdbc:postgresql://localhost/replaced-by-testcontainers   # @ServiceConnection (§9) supplies the real one
  username: app_owner
  password: app_owner
  hikari: { maximum-pool-size: 25, connection-timeout: 15000 }   # one pool shared by every cached test context
platform:
  environment: test
  web.schema.management: migrate
  security:
    edge: local
    schema.management: migrate
    access: { team-domain: test.cloudflareaccess.com, aud-tag: test }   # unused by the local edge
    cors.allowed-origins: ["http://localhost:5173"]
app:
  jobs.enabled: false             # tests run jobs explicitly through JobRunner (§9), never on a timer
  paging.cursor-key: dGVzdC1jdXJzb3Ita2V5LXRlc3QtY3Vyc29yLWtleS0xMjM0    # any 32+ bytes, base64; tests only
management:
  tracing.export.enabled: false
  opentelemetry.tracing.export.otlp.endpoint: http://localhost:4318/v1/traces   # unused: export is off
  otlp.metrics.export.enabled: false   # no collector in tests
```

Every `${VAR}` in the base file needs a value here, or the test context fails on an unresolved placeholder: auto-configuration conditions resolve them strictly.

## 04. Database

Two roles: `app_owner` owns the schema and runs migrations; `app_rw` is the runtime role and cannot alter DDL. Migrations are Flyway SQL under `db/migration`, numbered `V<yyyyMMddHHmm>__<snake_case>.sql`. Never edit a released file; ship a new version.

The libraries' tables (`idempotency_keys`, `roles`, `role_permissions`, `user_roles`) are **not** project migrations: each library runs its own Flyway instance with its own history table, before the app's Flyway, controlled by `platform.web.schema.management` and `platform.security.schema.management` (`validate` at boot, `migrate` in the migrate job). The project never copies library SQL.

### Migrations to create, in this order

| File | Source |
|---|---|
| `V202608280005__service_clients.sql` | below |
| `V202608280006__grants.sql` | below |
| `V202608280007__event_publication.sql` | the `schemas/v2/schema-postgresql*.sql` resources of `spring-modulith-events-jdbc` (§7) |
| `V202608280008__event_publication_cold.sql` | §7 |
| `V202608280009__job_run.sql` | below (§8) |
| `V202608280010__tenancy_principals.sql` | multi-tenant only (§12) |
| `V202608280011__<module>.sql` … | one per domain module, generated from its entities (§6), plus its retry tables (§8) |
| `R__seed_roles.sql` | repeatable: system roles and their authorities (below) |

**`V202608280005__service_clients.sql`**

```sql
-- machine callers (PrincipalKind.SERVICE); subject == client_id
CREATE TABLE service_clients (
    client_id   text PRIMARY KEY,
    description text NOT NULL,
    enabled     boolean NOT NULL DEFAULT true
    -- multi-tenant: add  , tenant_id uuid NOT NULL  here (§12)
);
CREATE TABLE service_client_roles (
    client_id text NOT NULL REFERENCES service_clients (client_id) ON DELETE CASCADE,
    role_name text NOT NULL REFERENCES roles (name),
    PRIMARY KEY (client_id, role_name)
);
```

**`V202608280006__grants.sql`**

```sql
-- app_rw is the runtime LOGIN role (password rotated by the deployment, this value is for local only).
-- Never write a dollar sign followed by a brace in a migration, not even in a comment: Flyway substitutes placeholders before parsing.
DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_rw') THEN CREATE ROLE app_rw LOGIN PASSWORD 'app_rw'; END IF; END $$;
GRANT USAGE ON SCHEMA public TO app_rw;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_rw;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO app_rw;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_rw;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO app_rw;
REVOKE ALL ON flyway_schema_history FROM app_rw; GRANT SELECT ON flyway_schema_history TO app_rw;
```

**`V202608280009__job_run.sql`**

```sql
-- one row per run of a ScheduledJob (§8); written by JobRunner, read by operators
CREATE TABLE job_run (
    id          uuid PRIMARY KEY,
    job_name    text NOT NULL,
    node_id     text NOT NULL,
    status      text NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT', 'ABORTED')),
    started_at  timestamptz NOT NULL,
    deadline_at timestamptz NOT NULL,
    finished_at timestamptz,
    error       text
);
CREATE INDEX job_run_by_job ON job_run (job_name, started_at DESC);
CREATE INDEX job_run_running ON job_run (job_name) WHERE status = 'RUNNING';
```

**`R__seed_roles.sql — regenerate whenever a permission enum changes`**

```sql
INSERT INTO roles (name, description, system) VALUES
  ('admin',  'Everything',        true),
  ('member', 'Day-to-day usage',  true),
  ('service','Machine callers',   true)
ON CONFLICT (name) DO UPDATE SET description = EXCLUDED.description, system = EXCLUDED.system;

-- one row per (role, authority); authorities must exist in a module permission enum (PermissionRegistry checks at boot)
INSERT INTO role_permissions (role_name, authority) VALUES
  ('admin',  '{{prefix}}:account:read'),
  ('admin',  '{{prefix}}:account:create'),
  ('admin',  '{{prefix}}:account:update'),
  ('member', '{{prefix}}:account:read')
ON CONFLICT DO NOTHING;
DELETE FROM role_permissions WHERE role_name IN ('admin','member','service')
  AND (role_name, authority) NOT IN (('admin','{{prefix}}:account:read'),('admin','{{prefix}}:account:create'),
                                     ('admin','{{prefix}}:account:update'),('member','{{prefix}}:account:read'));
```

### Table conventions for module migrations

- Primary keys `id uuid PRIMARY KEY` (UUIDv7 generated in Kotlin from the injected clock with `Ids.newId(clock)`, §5 — not Postgres 18's `uuidv7()`, which would read the database's clock instead of the one tests control).
- `created_at timestamptz NOT NULL`, `updated_at timestamptz NOT NULL`, `version bigint NOT NULL DEFAULT 0` for optimistic locking (ETag = version, §6).
- jOOQ generates `OffsetDateTime` for `timestamptz`. Every `TableField` type parameter is nullable regardless of `NOT NULL`, and so is a record attribute whose column has a `DEFAULT` (read it with `checkNotNull(...)`). The domain uses `Instant`; convert only at the repository boundary with two private extensions, `Instant.toDb() = atOffset(ZoneOffset.UTC)` and `OffsetDateTime.toInstant()`, and `filterNotNull()` results of `fetch(field)`. Do not configure a jOOQ `forcedType` converter: it would have to compile before codegen, which is circular in a single module.
- Monetary values as `numeric(19,4)` + `currency char(3)`, read into `platform-core`'s `Money(amount, CurrencyCode.of(code))`. A column whose currency the schema fixes (`net_huf`) needs no currency column. Statutory rounding is `roundedTo`/`roundedToStep` with an explicit `RoundingMode`, never `scaledToCurrency` (the ISO minor unit is a presentation convention).
- Keyset-paginated lists need an index on `(created_at, id)`.
- Soft delete only when the domain requires it; then `deleted_at timestamptz` and a partial index `WHERE deleted_at IS NULL`.
- Work that is retried (an outbound call, a delivery) is a table with `status`, `attempts`, `next_attempt_at`, `last_error` and a partial index on `next_attempt_at WHERE status = 'PENDING'` (§8).

### Migrate as a job

In non-local environments the container's entrypoint is the same jar. Run migrations before rollout with `java -jar app.jar --spring.main.web-application-type=none --spring.datasource.username=app_owner --spring.datasource.password=$OWNER_PW --platform.web.schema.management=migrate --platform.security.schema.management=migrate --app.jobs.enabled=false --app.migrate-only=true`; the app itself boots with `app_rw`, every schema owner validating only, so a deploy that skipped the job stops at boot with the property named. `{{App}}Application` honours `app.migrate-only` by exiting after context start (§5); `app.jobs.enabled=false` keeps the job scheduler (§8) from starting in that short-lived context.

## 05. Platform wiring

The libraries auto-configure everything except these project-owned pieces. Create every file in this section.

**`{{App}}Application.kt`**

```kotlin
package {{pkg}}

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.runApplication
import org.springframework.modulith.Modulithic
import kotlin.system.exitProcess

@SpringBootApplication
@ConfigurationPropertiesScan
@Modulithic(sharedModules = ["platform"])
class {{App}}Application

@Suppress("SpreadOperator") // the standard runApplication idiom
fun main(args: Array<String>) {
    val context = runApplication<{{App}}Application>(*args)
    if (context.environment.getProperty("app.migrate-only", Boolean::class.java, false)) {
        context.close()
        exitProcess(0)
    }
}
```

**`platform/ModuleMetadata.kt — every module may use platform's sub-packages and the jOOQ code generated into `platform.generated``**

```kotlin
package {{pkg}}.platform

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

@PackageInfo
@ApplicationModule(displayName = "Platform", type = ApplicationModule.Type.OPEN)
class ModuleMetadata
```

`platform` is the one module every other module may depend on (`allowedDependencies = ["platform"]`, §6). It is OPEN because its sub-packages (`jobs`, `mail`, `generated.jooq`) are what modules use; a closed module would expose only the types directly in `{{pkg}}.platform`. It never depends on a domain module.

**`platform/Ids.kt`**

```kotlin
package {{pkg}}.platform

import java.security.SecureRandom
import java.time.Clock
import java.util.UUID

/** UUIDv7 (RFC 9562) from the injected clock: time-ordered, so keyset paging and indexes stay local. */
object Ids {
    private const val RAND_A_BITS = 12
    private const val TIMESTAMP_SHIFT = 16
    private const val VERSION_7 = 0x7L
    private const val VARIANT_MASK = 0x3FFFFFFFFFFFFFFFL
    private val random = SecureRandom()

    fun newId(clock: Clock): UUID {
        val randA = random.nextInt(1 shl RAND_A_BITS).toLong()
        val msb = (clock.millis() shl TIMESTAMP_SHIFT) or (VERSION_7 shl RAND_A_BITS) or randA
        val lsb = (random.nextLong() and VARIANT_MASK) or Long.MIN_VALUE   // variant 10
        return UUID(msb, lsb)
    }
}
```

**`platform/security/JdbcPrincipalDirectory.kt`**

```kotlin
package {{pkg}}.platform.security

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.core.security.PrincipalKind
import hu.gergoimre.platform.security.edge.PrincipalDirectory
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import {{pkg}}.platform.generated.jooq.tables.references.ROLE_PERMISSIONS
import {{pkg}}.platform.generated.jooq.tables.references.SERVICE_CLIENTS
import {{pkg}}.platform.generated.jooq.tables.references.SERVICE_CLIENT_ROLES
import {{pkg}}.platform.generated.jooq.tables.references.USER_ROLES

/** Called by platform-security once per request after the edge verified the token. */
@Component
class JdbcPrincipalDirectory(private val dsl: DSLContext) : PrincipalDirectory {

    override fun findHumanByEmail(email: String): AppPrincipal? {
        val authorities = dsl.selectDistinct(ROLE_PERMISSIONS.AUTHORITY)
            .from(USER_ROLES).join(ROLE_PERMISSIONS).on(ROLE_PERMISSIONS.ROLE_NAME.eq(USER_ROLES.ROLE_NAME))
            .where(USER_ROLES.SUBJECT.eq(email))
            .fetch(ROLE_PERMISSIONS.AUTHORITY).filterNotNull().toSet()   // TableField types are nullable
        if (authorities.isEmpty()) return null            // unknown user -> 403 from the library
        return AppPrincipal(subject = email, kind = PrincipalKind.HUMAN, authorities = authorities)
    }

    override fun findServiceClient(clientId: String): AppPrincipal? {
        val client = dsl.fetchOne(SERVICE_CLIENTS, SERVICE_CLIENTS.CLIENT_ID.eq(clientId)) ?: return null
        if (client.enabled != true) return null
        val authorities = dsl.selectDistinct(ROLE_PERMISSIONS.AUTHORITY)
            .from(SERVICE_CLIENT_ROLES).join(ROLE_PERMISSIONS).on(ROLE_PERMISSIONS.ROLE_NAME.eq(SERVICE_CLIENT_ROLES.ROLE_NAME))
            .where(SERVICE_CLIENT_ROLES.CLIENT_ID.eq(clientId))
            .fetch(ROLE_PERMISSIONS.AUTHORITY).filterNotNull().toSet()
        return AppPrincipal(subject = clientId, kind = PrincipalKind.SERVICE, authorities = authorities)
    }
}
```

User provisioning (a row in `user_roles`) is a domain concern: the `account` module writes it when an account is created or its role changes. Never write `/dev/**` paths inside a `/** */` KDoc block — the `*/` ends the comment. Cache with Caffeine (`expireAfterWrite 30s`) only if request volume proves the two queries matter.

**`platform/security/DevTokenController.kt — local profile only; `platform.security.api.public-paths` in `application-local.yml` (§3) opens it on the API chain`**

```kotlin
package {{pkg}}.platform.security

import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.springframework.context.annotation.Profile
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Profile("local")
@RequestMapping("/dev/token")
class DevTokenController(private val minter: LocalTokenMinter) {
    // GET /dev/token?email=admin@local   -> bearer token for a human
    @GetMapping fun human(@RequestParam email: String) = mapOf("token" to minter.mintForHuman(email))
    // GET /dev/token/service?clientId=reporting
    @GetMapping("/service") fun service(@RequestParam clientId: String) = mapOf("token" to minter.mintForService(clientId))
}
```

**`platform/security/LocalUsersRunner.kt — local profile only`**

```kotlin
package {{pkg}}.platform.security

import org.jooq.DSLContext
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import {{pkg}}.platform.generated.jooq.tables.references.USER_ROLES

@Component
@Profile("local")
class LocalUsersRunner(private val dsl: DSLContext) : ApplicationRunner {
    override fun run(args: org.springframework.boot.ApplicationArguments) {
        dsl.insertInto(USER_ROLES).set(USER_ROLES.SUBJECT, "admin@local").set(USER_ROLES.ROLE_NAME, "admin").onConflictDoNothing().execute()
    }
}
```

The local-only classes stay in `platform.security`; the §9 coverage test excludes `/dev/**`. The public path is only ever set in `application-local.yml`, and the controller only exists under the `local` profile, so neither reaches a deployed environment.

Expired idempotency keys need no project code: `platform.web.idempotency.purge.enabled: true` (§3) makes platform-web delete them on its own schedule.

**`platform/web/PagingConfiguration.kt`**

```kotlin
package {{pkg}}.platform.web

import hu.gergoimre.platform.core.paging.CursorCodec
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.Base64

@Configuration
class PagingConfiguration {
    // app.paging.cursor-key: 32+ random bytes, base64, from the environment; the previous key stays readable during a rotation
    @Bean fun cursorCodec(
        @Value("\${app.paging.cursor-key}") key: String,
        @Value("\${app.paging.previous-cursor-key:}") previous: String,
    ) = CursorCodec(
        currentKey = Base64.getDecoder().decode(key),
        previousKeys = listOfNotNull(previous.takeIf { it.isNotBlank() }?.let { Base64.getDecoder().decode(it) }),
    )
}
```

## 06. Domain module

Generate this shape for every entry in `{{modules}}`. The example module is `account` with entity `Account(id, email, displayName, status)`; substitute the real entities and operations.

**`account/ModuleMetadata.kt — the module's declaration`**

```kotlin
package {{pkg}}.account

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

@PackageInfo
@ApplicationModule(displayName = "Account", allowedDependencies = ["platform"])
class ModuleMetadata
```

Kotlin cannot write `package-info.java`, and a `package-info.kt` holding only `@file:` annotations compiles to no class at all, so Modulith would never see the declaration. `@PackageInfo` makes a type stand in for the package instead: one `ModuleMetadata` per module package, and one per named interface below.

**`account/api/ModuleMetadata.kt`**

```kotlin
package {{pkg}}.account.api

import org.springframework.modulith.NamedInterface
import org.springframework.modulith.PackageInfo

@PackageInfo
@NamedInterface("api")
class ModuleMetadata
```

**`account/events/ModuleMetadata.kt`**

```kotlin
package {{pkg}}.account.events

import org.springframework.modulith.NamedInterface
import org.springframework.modulith.PackageInfo

@PackageInfo
@NamedInterface("events")
class ModuleMetadata
```

Sub-packages of a module are internal unless declared as a named interface. A module that consumes another module's `api` lists it: `allowedDependencies = ["platform", "account :: api"]`. Never list `internal`.

**`account/AccountPermission.kt`**

```kotlin
package {{pkg}}.account

import hu.gergoimre.platform.core.security.Permission
import hu.gergoimre.platform.security.authz.PermissionSet
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

enum class AccountPermission(override val authority: String) : Permission {
    READ("{{prefix}}:account:read"),
    CREATE("{{prefix}}:account:create"),
    UPDATE("{{prefix}}:account:update"),
}

@Configuration
class AccountPermissionsConfiguration {
    // PermissionRegistry validates at boot that every @HasAuthority value and every
    // role_permissions.authority row is declared in exactly one module's set.
    @Bean fun accountPermissions() = PermissionSet(AccountPermission.entries)
}
```

Each module declares its own `PermissionSet` bean next to its enum. Collecting them in `platform` would make `platform` depend on every module while every module depends on `platform`, a cycle `ModularityTest` rejects.

**`account/api/AccountError.kt — in `api/` so a caller scoped to `account :: api` can catch or rethrow it`**

```kotlin
package {{pkg}}.account.api

import hu.gergoimre.platform.core.error.ErrorType
import hu.gergoimre.platform.core.error.PlatformException
import java.util.UUID

enum class AccountError(override val code: String, override val status: Int) : ErrorType {
    NOT_FOUND("account.not_found", 404),
    EMAIL_TAKEN("account.email_taken", 409),
    SUSPENDED("account.suspended", 422),
    STALE("account.stale", 409),
}

class AccountNotFound(id: UUID) : PlatformException(AccountError.NOT_FOUND, properties = mapOf("accountId" to id))
class EmailTaken(email: String) : PlatformException(AccountError.EMAIL_TAKEN, properties = mapOf("email" to email))
class StaleAccount(id: UUID) : PlatformException(AccountError.STALE, properties = mapOf("accountId" to id))
```

`platform-web` renders any `PlatformException` as RFC 9457: `status` and `code` from the `ErrorType`, `detail` from `ErrorType.message` (derived from the code — `account.not_found` → "Not found" — override `message` in the enum only when a better sentence is worth it), plus `traceId`, `timestamp` and the `properties` map. Never catch these in controllers.

**`account/api/AccountApi.kt — what other modules may use`**

```kotlin
package {{pkg}}.account.api

import java.util.UUID

data class AccountSummary(val id: UUID, val email: String, val displayName: String)

interface AccountApi {
    fun find(id: UUID): AccountSummary?
}
```

**`account/events/AccountCreated.kt`**

```kotlin
package {{pkg}}.account.events

import hu.gergoimre.platform.core.event.DomainEvent
import java.time.Instant
import java.util.UUID

data class AccountCreated(
    override val eventId: UUID, override val occurredAt: Instant, override val version: Int = 1,
    val accountId: UUID, val email: String,
) : DomainEvent
```

**`account/web/AccountController.kt`**

```kotlin
package {{pkg}}.account.web

import hu.gergoimre.platform.core.security.AppPrincipal
import hu.gergoimre.platform.security.authz.HasAuthority
import hu.gergoimre.platform.web.etag.ETagSupport
import hu.gergoimre.platform.web.idempotency.RequiresIdempotencyKey
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID
import {{pkg}}.account.internal.Account
import {{pkg}}.account.internal.AccountService

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController(private val accounts: AccountService) {

    @PostMapping
    @HasAuthority("{{prefix}}:account:create")
    @RequiresIdempotencyKey
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody body: CreateAccountRequest, principal: AppPrincipal): AccountResponse =
        accounts.create(body.email, body.displayName, createdBy = principal.subject).toResponse()

    @GetMapping("/{id}")
    @HasAuthority("{{prefix}}:account:read")
    fun get(@PathVariable id: UUID): ResponseEntity<AccountResponse> {
        val account = accounts.get(id)
        return ResponseEntity.ok().eTag(ETagSupport.toETag(account.version)).body(account.toResponse())
    }

    @PatchMapping("/{id}")
    @HasAuthority("{{prefix}}:account:update")
    fun update(@PathVariable id: UUID, @Valid @RequestBody body: UpdateAccountRequest, request: HttpServletRequest): AccountResponse {
        ETagSupport.requireIfMatch(request, accounts.get(id).version, required = true)   // 428 without If-Match, 409 when stale
        return accounts.rename(id, body.displayName).toResponse()
    }

    @GetMapping
    @HasAuthority("{{prefix}}:account:read")
    fun list(@RequestParam(required = false) cursor: String?, @RequestParam(defaultValue = "50") size: Int): PageResponse<AccountResponse> =
        accounts.list(cursor, size.coerceIn(1, MAX_PAGE_SIZE)).let { PageResponse(it.items.map { a -> a.toResponse() }, it.nextCursor) }

    private companion object { const val MAX_PAGE_SIZE = 200 }
}

data class CreateAccountRequest(@field:Email val email: String, @field:Size(min = 1, max = 120) val displayName: String)
data class UpdateAccountRequest(@field:Size(min = 1, max = 120) val displayName: String)
data class AccountResponse(val id: UUID, val email: String, val displayName: String, val status: String)
data class PageResponse<T>(val items: List<T>, val nextCursor: String?)

private fun Account.toResponse() = AccountResponse(id, email, displayName, status.name)
```

- Request DTOs: `@field:`-targeted Bean Validation, no defaults for required fields.
- Responses are DTOs, never jOOQ records or domain objects. `toResponse()` is a private extension in the same file.
- A `Money` field in a DTO needs no mapping: platform-web writes it as `{"amount":"10.00","currency":"EUR"}`.
- Path `/api/v1/<plural>`; breaking changes go to `/api/v2`, never a modified v1.

**`account/internal/Account.kt`**

```kotlin
package {{pkg}}.account.internal

import java.time.Instant
import java.util.UUID

enum class AccountStatus { ACTIVE, SUSPENDED }

data class Account(
    val id: UUID,
    val email: String,
    val displayName: String,
    val status: AccountStatus,
    val createdBy: String,
    val createdAt: Instant,
    val version: Long,
) {
    companion object {
        fun new(id: UUID, email: String, displayName: String, createdBy: String, now: Instant) =
            Account(id, email, displayName, AccountStatus.ACTIVE, createdBy, now, version = 0)
    }
}
```

**`account/internal/AccountService.kt`**

```kotlin
package {{pkg}}.account.internal

import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID
import {{pkg}}.account.api.AccountNotFound
import {{pkg}}.account.api.EmailTaken
import {{pkg}}.account.api.AccountApi
import {{pkg}}.account.api.AccountSummary
import {{pkg}}.account.events.AccountCreated
import {{pkg}}.platform.Ids

@Service
class AccountService(
    private val repository: AccountRepository,
    private val welcomeEmails: WelcomeEmailRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : AccountApi {

    @Transactional
    fun create(email: String, displayName: String, createdBy: String): Account {
        if (repository.existsByEmail(email)) throw EmailTaken(email)
        val account = repository.insert(Account.new(Ids.newId(clock), email, displayName, createdBy, clock.instant()))
        repository.grantRole(subject = email, role = "member")
        welcomeEmails.queue(account.id, email, clock.instant())   // sent and retried by SendWelcomeEmailsJob (§8)
        events.publishEvent(AccountCreated(Ids.newId(clock), clock.instant(), accountId = account.id, email = email))
        return account
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): Account = repository.findById(id) ?: throw AccountNotFound(id)

    @Transactional
    fun rename(id: UUID, displayName: String): Account = repository.update(get(id).copy(displayName = displayName), clock.instant())

    @Transactional(readOnly = true)
    fun list(cursor: String?, size: Int): Page<Account> = repository.list(cursor, size)

    override fun find(id: UUID): AccountSummary? = repository.findById(id)?.let { AccountSummary(it.id, it.email, it.displayName) }
}
```

**`account/internal/AccountRepository.kt — jOOQ, keyset paging`**

```kotlin
package {{pkg}}.account.internal

import hu.gergoimre.platform.core.paging.Cursor
import hu.gergoimre.platform.core.paging.CursorCodec
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.account.api.StaleAccount
import {{pkg}}.platform.generated.jooq.tables.records.AccountsRecord
import {{pkg}}.platform.generated.jooq.tables.references.ACCOUNTS
import {{pkg}}.platform.generated.jooq.tables.references.USER_ROLES

@Repository
class AccountRepository(private val dsl: DSLContext, private val cursors: CursorCodec) {

    fun findById(id: UUID): Account? = dsl.selectFrom(ACCOUNTS).where(ACCOUNTS.ID.eq(id)).fetchOne()?.toDomain()

    fun existsByEmail(email: String): Boolean = dsl.fetchExists(ACCOUNTS, ACCOUNTS.EMAIL.eq(email))

    fun insert(a: Account): Account = dsl.insertInto(ACCOUNTS)
        .set(ACCOUNTS.ID, a.id).set(ACCOUNTS.EMAIL, a.email).set(ACCOUNTS.DISPLAY_NAME, a.displayName)
        .set(ACCOUNTS.STATUS, a.status.name).set(ACCOUNTS.CREATED_BY, a.createdBy)
        .set(ACCOUNTS.CREATED_AT, a.createdAt.toDb()).set(ACCOUNTS.UPDATED_AT, a.createdAt.toDb())
        .returning().fetchSingle().toDomain()

    /** Optimistic lock: only the row still at [Account.version] is updated, else [StaleAccount] (409). */
    fun update(a: Account, now: Instant): Account = dsl.update(ACCOUNTS)
        .set(ACCOUNTS.DISPLAY_NAME, a.displayName).set(ACCOUNTS.STATUS, a.status.name)
        .set(ACCOUNTS.UPDATED_AT, now.toDb()).set(ACCOUNTS.VERSION, ACCOUNTS.VERSION.plus(1))
        .where(ACCOUNTS.ID.eq(a.id)).and(ACCOUNTS.VERSION.eq(a.version))
        .returning().fetchOne()?.toDomain() ?: throw StaleAccount(a.id)

    fun grantRole(subject: String, role: String) {
        dsl.insertInto(USER_ROLES).set(USER_ROLES.SUBJECT, subject).set(USER_ROLES.ROLE_NAME, role).onConflictDoNothing().execute()
    }

    fun list(cursor: String?, size: Int): Page<Account> {
        val after = cursor?.let { cursors.decode(Cursor(it)) }
        val condition = if (after == null) {
            DSL.noCondition()
        } else {
            val createdAt = Instant.parse(after.getValue("t")).toDb()
            DSL.row(ACCOUNTS.CREATED_AT, ACCOUNTS.ID).gt(createdAt, UUID.fromString(after.getValue("id")))
        }
        val rows = dsl.selectFrom(ACCOUNTS).where(condition)
            .orderBy(ACCOUNTS.CREATED_AT, ACCOUNTS.ID).limit(size + 1)
            .fetch { it.toDomain() }
        val page = rows.take(size)
        if (rows.size <= size) return Page(page, null)
        val last = page.last()
        return Page(page, cursors.encode(mapOf("t" to last.createdAt.toString(), "id" to last.id.toString())).token)
    }

    // version has a DEFAULT, so jOOQ types it nullable even though the column is NOT NULL
    private fun AccountsRecord.toDomain() =
        Account(id, email, displayName, AccountStatus.valueOf(status), createdBy, createdAt.toInstant(), checkNotNull(version))

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}

data class Page<T>(val items: List<T>, val nextCursor: String?)
```

`CursorCodec` is not auto-configured: `platform/web/PagingConfiguration.kt` (§5) declares it from the secret `app.paging.cursor-key`. A tampered cursor is rendered by the library as 400 `paging.invalid_cursor`.

Listeners in other modules react to events with `@ApplicationModuleListener` (async, after commit, persisted by the Modulith JDBC registry, retried by state, §7). A listener that needs slow or retryable work writes a pending row in its own module's table, and a job does the work (§8).

## 07. Events

Modules communicate two ways. **Synchronous calls** through the other module's `api/` interface when the caller needs an answer or must fail if the other module fails. **Domain events** when a module announces a fact and must not care who reacts. Both are enforced by Modulith; nothing else crosses a module boundary.

### Synchronous calls

- Use for queries (`AccountApi.find(id)`) and for commands that are part of the caller's own operation and must roll back with it (`BillingApi.reserveCredit(...)` inside an order creation).
- The interface and its DTOs live in `<module>/api/`; the implementation is the module's own `@Service` (§6: `AccountService : AccountApi`). The caller injects the interface and declares `"account :: api"` in its `ModuleMetadata`.
- Errors cross the boundary as the callee's `PlatformException`s; the caller does not translate them.
- Same transaction: a call from a `@Transactional` service joins it. A cycle between two modules' `api`s is rejected by `ModularityTest` — resolve it by moving the shared piece into the lower module or replacing one direction with an event.

**`billing/internal/InvoiceService.kt — synchronous cross-module call`**

```kotlin
@Service
class InvoiceService(private val accounts: AccountApi, private val repository: InvoiceRepository, private val clock: Clock) {
    @Transactional
    fun issue(accountId: UUID, lines: List<InvoiceLine>): Invoice {
        val account = accounts.find(accountId) ?: throw AccountNotFound(accountId)   // callee's error type, unchanged
        return repository.insert(Invoice.new(Ids.newId(clock), account.id, account.email, lines, clock.instant()))
    }
}
```

### Domain events

Persisted by Spring Modulith's JDBC event publication registry: a publication is written in the publishing transaction (`PUBLISHED`), handed to the listener asynchronously after commit (`PROCESSING`), and archived as `COMPLETED` when the listener returns. A listener that throws leaves it `FAILED`; a publication stuck before or during processing is marked `FAILED` by the staleness monitor; failed ones are resubmitted by a job until the attempt budget runs out, then `ABANDONED` with an alert (below). No message broker is part of the base.

### Schema

Add one migration, `V202608280007__event_publication.sql`, containing `org/springframework/modulith/events/jdbc/schemas/v2/schema-postgresql.sql` and `.../schemas/v2/schema-postgresql-archive.sql` from the `spring-modulith-events-jdbc` jar of the pinned version, concatenated (publication table plus the archive table used by `completion-mode: archive`). The `v1` files next to them are the legacy layout without the 2.x `status`, `completion_attempts` and `last_resubmission_date` columns; a new project never uses them. Do not enable `spring.modulith.events.jdbc.schema-initialization`; Flyway owns DDL.

### Contract

- An event is an immutable `data class` in `<module>/events/` implementing `platform-core`'s `DomainEvent` (`eventId`, `occurredAt`, `version`). Name it in the past tense: `AccountCreated`, `InvoiceIssued`.
- Payload carries ids and the facts that changed, never entities or jOOQ records. Adding a field is a new `version` with a default so archived publications still deserialize; removing or renaming a field is a new event class.
- The registry stores the payload as JSON written by Boot's `JsonMapper`, so a `Money` in it follows platform-web's `MoneyJacksonModule`. Carry amounts as `amount: String` + `currency: CurrencyCode` so a stored event can't change shape with that module.
- Published only from a `@Transactional` service method through `ApplicationEventPublisher`, after the state change it describes is written.
- Consumed only with `@ApplicationModuleListener` (= `@Async @Transactional(REQUIRES_NEW) @TransactionalEventListener`). Listeners are idempotent: the same publication is delivered again after a failure, a crash or a resubmission.
- A listener only updates its own module's state, which includes writing a pending row that a job works through (§8). Outbound calls, retries and long work never run inside a listener.
- The publishing module never depends on who listens; a module reacting to another module's event depends on `<module> :: events` in its `ModuleMetadata`.

**`billing/ModuleMetadata.kt — depending on another module's api and events`**

```kotlin
package {{pkg}}.billing

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

@PackageInfo
@ApplicationModule(displayName = "Billing", allowedDependencies = ["platform", "account :: api", "account :: events"])
class ModuleMetadata
```

**`billing/internal/ProvisionCustomerOnAccountCreated.kt — cross-module reaction; name listeners by what they do, two modules listening to the same event with the same class name collide as bean names`**

```kotlin
package {{pkg}}.billing.internal

import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.stereotype.Component
import {{pkg}}.account.events.AccountCreated

@Component
class ProvisionCustomerOnAccountCreated(private val customers: CustomerService) {
    @ApplicationModuleListener
    fun on(event: AccountCreated) = customers.ensureCustomerFor(event.accountId)   // idempotent: insert ... on conflict do nothing
}
```

### Recovery: staleness, resubmission, abandonment

A publication is retried by state, never lost and never retried forever:

| State | Who moves it on |
|---|---|
| `PUBLISHED` | the async listener picks it up after commit; still `PUBLISHED` after `staleness.published` (the node died before dispatch) → `FAILED` |
| `PROCESSING` | the listener returns → `COMPLETED` (archived) or throws → `FAILED`; still `PROCESSING` after `staleness.processing` (the node died mid-listener) → `FAILED` |
| `FAILED` | `ResubmitFailedPublicationsJob` below resubmits it every 5 minutes → `RESUBMITTED` → `PROCESSING` |
| `ABANDONED` | terminal: it failed `resubmission.abandon-after-attempts` times (§3). Counted by the job below; `app_events_abandoned > 0` pages someone |

`republish-outstanding-events-on-restart` stays `false`: on restart it republishes everything incomplete, including publications another instance is still processing. The staleness monitor (Modulith's own scheduled task, active because §3 sets non-zero limits) and the job below cover the crash cases instead, from any instance.

**`platform/events/ResubmitFailedPublicationsJob.kt`**

```kotlin
package {{pkg}}.platform.events

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.springframework.modulith.events.AbandonedEventPublications
import org.springframework.modulith.events.FailedEventPublications
import org.springframework.modulith.events.ResubmissionOptions
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.ScheduledJob

/** Retries failed publications; their attempt budget is spring.modulith.events.resubmission.abandon-after-attempts. */
class ResubmitFailedPublicationsJob(
    private val failed: FailedEventPublications,
    private val abandoned: AbandonedEventPublications,
    meters: MeterRegistry,
) : ScheduledJob {
    private val abandonedCount = AtomicInteger()

    init {
        Gauge.builder("app.events.abandoned", abandonedCount) { it.get().toDouble() }.register(meters)
    }

    override val name = "platform.resubmit-failed-publications"
    override val schedule = JobSchedule.FixedDelay(Duration.ofMinutes(5))
    override val timeout: Duration = Duration.ofMinutes(2)

    override fun run(context: JobContext) {
        failed.resubmit(ResubmissionOptions.defaults().withBatchSize(BATCH).withMinAge(Duration.ofMinutes(1)))
        abandonedCount.set(abandoned.findAll().size)
    }

    private companion object { const val BATCH = 100 }
}
```

An abandoned publication stays in `event_publication_archive` with status `ABANDONED` until someone acts: fix the cause, publish the event again by hand (its JSON is in `serialized_event`), then remove the entry with `AbandonedEventPublications.deletePublications { it.identifier == id }`. The cold-storage job below moves only `COMPLETED` rows, so nothing abandoned leaves the archive unseen.

### Retention: nothing is deleted

Completed publications go to Modulith's `event_publication_archive` (`completion-mode: archive`). They are never deleted; a daily job moves `COMPLETED` rows older than 30 days into a project-owned cold table that a later exporter (S3 or similar) drains. Migration `V202608280008__event_publication_cold.sql`:

**`V202608280008__event_publication_cold.sql`**

```sql
CREATE TABLE event_publication_cold (
    id                  uuid PRIMARY KEY,
    listener_id         text NOT NULL,
    event_type          text NOT NULL,
    serialized_event    text NOT NULL,
    publication_date    timestamptz NOT NULL,
    completion_date     timestamptz NOT NULL,
    completion_attempts int,
    moved_at            timestamptz NOT NULL,
    exported_at         timestamptz            -- set by the future exporter; NULL = still to ship
);
CREATE INDEX event_publication_cold_unexported ON event_publication_cold (moved_at) WHERE exported_at IS NULL;
```

**`platform/events/PublicationArchiveRepository.kt`**

```kotlin
package {{pkg}}.platform.events

import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_ARCHIVE
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_COLD

@Repository
class PublicationArchiveRepository(private val dsl: DSLContext) {

    /** Moves up to [batch] COMPLETED publications finished before [cutoff] into the cold table; returns how many moved. */
    fun moveCompletedToCold(cutoff: Instant, now: Instant, batch: Int): Int = dsl.transactionResult { tx ->
        val ctx = tx.dsl()
        val archive = EVENT_PUBLICATION_ARCHIVE
        val cold = EVENT_PUBLICATION_COLD
        val ids = ctx.select(archive.ID).from(archive)
            .where(archive.STATUS.eq("COMPLETED")).and(archive.COMPLETION_DATE.lt(cutoff.toDb()))
            .orderBy(archive.COMPLETION_DATE).limit(batch).forUpdate().skipLocked()
            .fetch(archive.ID).filterNotNull()
        if (ids.isNotEmpty()) {
            ctx.insertInto(cold, cold.ID, cold.LISTENER_ID, cold.EVENT_TYPE, cold.SERIALIZED_EVENT,
                    cold.PUBLICATION_DATE, cold.COMPLETION_DATE, cold.COMPLETION_ATTEMPTS, cold.MOVED_AT)
                .select(ctx.select(archive.ID, archive.LISTENER_ID, archive.EVENT_TYPE, archive.SERIALIZED_EVENT,
                        archive.PUBLICATION_DATE, archive.COMPLETION_DATE, archive.COMPLETION_ATTEMPTS, DSL.inline(now.toDb()))
                    .from(archive).where(archive.ID.`in`(ids)))
                .onConflictDoNothing().execute()
            ctx.deleteFrom(archive).where(archive.ID.`in`(ids)).execute()
        }
        ids.size
    }

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
```

**`platform/events/ColdStoreArchivedPublicationsJob.kt`**

```kotlin
package {{pkg}}.platform.events

import java.time.Clock
import java.time.Duration
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.ScheduledJob

class ColdStoreArchivedPublicationsJob(private val archive: PublicationArchiveRepository, private val clock: Clock) : ScheduledJob {
    override val name = "platform.cold-store-archived-publications"
    override val schedule = JobSchedule.Cron("0 0 3 * * *")   // 03:00 in platform.clock.zone
    override val timeout: Duration = Duration.ofMinutes(10)

    override fun run(context: JobContext) {
        val cutoff = clock.instant().minus(Duration.ofDays(RETAIN_DAYS))
        do {
            context.checkDeadline()
            val moved = archive.moveCompletedToCold(cutoff, clock.instant(), BATCH)
        } while (moved == BATCH)
    }

    private companion object {
        const val RETAIN_DAYS = 30L
        const val BATCH = 1000
    }
}
```

**`platform/events/EventsJobsConfiguration.kt`**

```kotlin
package {{pkg}}.platform.events

import io.micrometer.core.instrument.MeterRegistry
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.modulith.events.AbandonedEventPublications
import org.springframework.modulith.events.FailedEventPublications
import java.time.Clock
import {{pkg}}.platform.jobs.ScheduledJob

@Configuration
class EventsJobsConfiguration {
    @Bean
    fun resubmitFailedPublications(
        failed: FailedEventPublications,
        abandoned: AbandonedEventPublications,
        meters: MeterRegistry,
    ): ScheduledJob = ResubmitFailedPublicationsJob(failed, abandoned, meters)

    @Bean fun coldStoreArchivedPublications(archive: PublicationArchiveRepository, clock: Clock): ScheduledJob =
        ColdStoreArchivedPublicationsJob(archive, clock)
}
```

Each batch's insert and delete run in one transaction, so a row is in exactly one of the two tables at all times. The exporter, when built, is another job: read `exported_at IS NULL` in batches, write to object storage, set `exported_at`; only then may a separate retention decision delete cold rows.

### Testing

**`test/.../billing/BillingEventsTest.kt`**

```kotlin
@ApplicationModuleTest(extraIncludes = ["account"])
class BillingEventsTest : IntegrationTest() {
    @Autowired lateinit var customers: CustomerService

    @Test
    fun `account creation provisions a customer`(scenario: org.springframework.modulith.test.Scenario) {
        val id = UUID.randomUUID()
        scenario.publish(AccountCreated(UUID.randomUUID(), clock.instant(), accountId = id, email = "e@x.io"))
            .andWaitForStateChange { customers.findByAccount(id) != null }   // waits until the supplier returns true
            .andVerify { it shouldBe true }
    }
}
```

Module tests use `@ApplicationModuleTest` so only the module under test and its declared dependencies boot; a publishing module's test asserts the event with `scenario.stimulate { service.create(...) }.andWaitForEventOfType(AccountCreated::class.java).toArriveAndVerify { ... }`. The `ModularityTest` (§9) fails when a listener reaches into another module's `internal`.

### Externalizing later

If a broker is introduced, annotate the event with `@Externalized("<topic>::#{#this.accountId}")` and add the matching `spring-modulith-events-<kafka|amqp|sqs>` starter; nothing else in the module changes. Not part of the base.

## 08. Background work

Three mechanisms, each with one job:

| Need | Mechanism |
|---|---|
| Something must happen on a schedule (a nightly run, draining a queue every 30 s) | a `ScheduledJob`, run by `JobRunner` on Spring's scheduler |
| A piece of work can fail and must be retried (an email, a webhook, a call to a tax authority) | a row with a state, an attempt count and a `next_attempt_at`, worked through by a job |
| Another module must react reliably to a fact | a domain event through Modulith's JDBC registry (§7) |

### Jobs

Spring's scheduler fires the trigger; `JobRunner` makes the run safe:

- **One at a time across instances.** Before running, it takes a Postgres advisory lock named after the job on a connection of its own, inside a transaction it rolls back afterwards. Another instance that fires the same trigger finds the lock taken and skips that run. The lock is released whenever that transaction ends, including when the process dies, so a crash never leaves a job locked.
- **Recorded.** Every run is a `job_run` row: `RUNNING` with a deadline, then `SUCCEEDED`, `FAILED`, `TIMED_OUT` or `ABORTED`. A `RUNNING` row found by the next holder of the lock belonged to a process that died mid-run; it becomes `ABORTED`.
- **Time-limited.** Each job declares a `timeout`. The job calls `context.checkDeadline()` between batches and stops when it is up; at the deadline the runner also interrupts the job's thread. The lock is held until the job really stops, so two runs never overlap.
- **Alerting.** A `FAILED` or `TIMED_OUT` run is an `ERROR` log line and an `app_job_runs_total{job, outcome}` increment; `app_job_last_success_seconds{job}` says when each job last succeeded. The Prometheus rules below turn those into alerts. `ABORTED` (a deploy or crash cut a run short) is a `WARN` and does not page on its own; `JobNotSucceeding` catches a job that keeps being cut short.
- **Idempotent, by the job's own design.** A run can be cut short at any point (deadline, deploy, crash) and the next run must pick up correctly: select work by its state, not by "since the last run"; guard every update with the state you read; give every outbound call an idempotency key.

**`platform/jobs/ScheduledJob.kt`**

```kotlin
package {{pkg}}.platform.jobs

import java.time.Clock
import java.time.Duration
import java.time.Instant

/** Recurring work. JobRunner runs it; nothing else calls [run]. */
interface ScheduledJob {
    /** `<module>.<verb-noun>`, stable forever: job_run history and the cluster-wide lock are keyed by it. */
    val name: String
    val schedule: JobSchedule
    /** Upper bound for one run; keep it well under the schedule's interval. */
    val timeout: Duration
    fun run(context: JobContext)
}

sealed interface JobSchedule {
    /** Spring's six-field cron, evaluated in platform.clock.zone. */
    data class Cron(val expression: String) : JobSchedule

    /** This long between the end of one run and the start of the next; the first run starts this long after boot. */
    data class FixedDelay(val delay: Duration) : JobSchedule
}

class JobContext(val deadline: Instant, private val clock: Clock) {
    /** Call between batches: throws [JobDeadlineExceeded] once the run is out of time or interrupted. */
    fun checkDeadline() {
        if (Thread.currentThread().isInterrupted || !clock.instant().isBefore(deadline)) throw JobDeadlineExceeded(deadline)
    }
}

class JobDeadlineExceeded(deadline: Instant) : RuntimeException("Job deadline $deadline passed")

enum class JobStatus { RUNNING, SUCCEEDED, FAILED, TIMED_OUT, ABORTED }
```

**`platform/jobs/JobRunRepository.kt`**

```kotlin
package {{pkg}}.platform.jobs

import org.jooq.DSLContext
import org.jooq.SQLDialect
import org.jooq.impl.DSL
import org.jooq.impl.SQLDataType
import org.springframework.stereotype.Repository
import java.sql.Connection
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.platform.generated.jooq.tables.references.JOB_RUN

@Repository
class JobRunRepository(private val dsl: DSLContext) {

    /** Takes the job's advisory lock for the transaction open on [connection]; false if another session holds it. */
    fun tryLock(connection: Connection, jobName: String): Boolean =
        DSL.using(connection, SQLDialect.POSTGRES)
            .select(DSL.field("pg_try_advisory_xact_lock(hashtextextended({0}, 0))", SQLDataType.BOOLEAN, DSL.value(jobName)))
            .fetchSingle().value1() == true

    /** Only called while holding the job's lock, so a RUNNING row can only belong to a process that died mid-run. */
    fun abortRunning(jobName: String, now: Instant): Int =
        dsl.update(JOB_RUN)
            .set(JOB_RUN.STATUS, JobStatus.ABORTED.name)
            .set(JOB_RUN.FINISHED_AT, now.toDb())
            .set(JOB_RUN.ERROR, "the process running it stopped before it finished")
            .where(JOB_RUN.JOB_NAME.eq(jobName)).and(JOB_RUN.STATUS.eq(JobStatus.RUNNING.name))
            .execute()

    fun start(id: UUID, jobName: String, nodeId: String, startedAt: Instant, deadlineAt: Instant) {
        dsl.insertInto(JOB_RUN)
            .set(JOB_RUN.ID, id).set(JOB_RUN.JOB_NAME, jobName).set(JOB_RUN.NODE_ID, nodeId)
            .set(JOB_RUN.STATUS, JobStatus.RUNNING.name)
            .set(JOB_RUN.STARTED_AT, startedAt.toDb()).set(JOB_RUN.DEADLINE_AT, deadlineAt.toDb())
            .execute()
    }

    fun finish(id: UUID, status: JobStatus, finishedAt: Instant, error: String?) {
        dsl.update(JOB_RUN)
            .set(JOB_RUN.STATUS, status.name).set(JOB_RUN.FINISHED_AT, finishedAt.toDb()).set(JOB_RUN.ERROR, error)
            .where(JOB_RUN.ID.eq(id))
            .execute()
    }

    fun lastSucceededAt(jobName: String): Instant? =
        dsl.select(DSL.max(JOB_RUN.FINISHED_AT)).from(JOB_RUN)
            .where(JOB_RUN.JOB_NAME.eq(jobName)).and(JOB_RUN.STATUS.eq(JobStatus.SUCCEEDED.name))
            .fetchOne()?.value1()?.toInstant()

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
```

**`platform/jobs/JobRunner.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.sql.DataSource
import {{pkg}}.platform.Ids

/** Runs a ScheduledJob at most once at a time across all instances, records it in job_run, enforces its timeout, alerts on failure. */
@Component
class JobRunner(
    private val dataSource: DataSource,
    private val runs: JobRunRepository,
    private val meters: MeterRegistry,
    private val clock: Clock,
    @Value("\${HOSTNAME:local}") private val nodeId: String,
) {
    private val log = LoggerFactory.getLogger(JobRunner::class.java)
    private val lastSuccess = ConcurrentHashMap<String, AtomicLong>()

    /** Runs [job] now and returns how the run ended, or null if another instance is running it. */
    fun run(job: ScheduledJob): JobStatus? =
        dataSource.connection.use { lockConnection ->
            lockConnection.autoCommit = false
            try {
                if (!runs.tryLock(lockConnection, job.name)) return null
                runLocked(job)
            } finally {
                lockConnection.rollback()   // ends the lock's transaction, which releases the lock
            }
        }

    /** Registers the job's last-success gauge, seeded from job_run so a restart does not look like a stalled job. */
    fun track(job: ScheduledJob) {
        lastSuccessSeconds(job.name)
    }

    private fun runLocked(job: ScheduledJob): JobStatus {
        val aborted = runs.abortRunning(job.name, clock.instant())
        if (aborted > 0) {
            log.warn("job {}: {} earlier run(s) never finished and are now ABORTED", job.name, aborted)
            count(job, JobStatus.ABORTED, aborted.toDouble())
        }
        val runId = Ids.newId(clock)
        val startedAt = clock.instant()
        val deadline = startedAt.plus(job.timeout)
        runs.start(runId, job.name, nodeId, startedAt, deadline)
        val outcome = execute(job, JobContext(deadline, clock))
        runs.finish(runId, outcome.status, clock.instant(), outcome.detail)
        count(job, outcome.status, 1.0)
        if (outcome.status == JobStatus.SUCCEEDED) {
            lastSuccessSeconds(job.name).set(clock.instant().epochSecond)
        } else {
            log.error("job {} {}: {}", job.name, outcome.status, outcome.detail, outcome.cause)
        }
        return outcome.status
    }

    @Suppress("TooGenericExceptionCaught") // whatever a job throws, Errors included, is recorded as its outcome
    private fun execute(job: ScheduledJob, context: JobContext): Outcome {
        var failure: Throwable? = null
        val worker = Thread.ofVirtual().name("job-${job.name}").start {
            try {
                job.run(context)
            } catch (e: Throwable) {
                failure = e
            }
        }
        if (!worker.join(job.timeout)) {
            log.error("job {} is still running at its {} deadline; interrupting it", job.name, job.timeout)
            worker.interrupt()
            worker.join()   // keep the lock until the job has really stopped
            return Outcome(JobStatus.TIMED_OUT, "ran past its ${job.timeout} timeout", null)
        }
        return when (val error = failure) {
            null -> Outcome(JobStatus.SUCCEEDED, null, null)
            is JobDeadlineExceeded -> Outcome(JobStatus.TIMED_OUT, error.message, null)
            else -> Outcome(JobStatus.FAILED, error.toString().take(MAX_ERROR_LENGTH), error)
        }
    }

    private fun count(job: ScheduledJob, status: JobStatus, amount: Double) =
        meters.counter("app.job.runs", "job", job.name, "outcome", status.name.lowercase()).increment(amount)

    private fun lastSuccessSeconds(jobName: String): AtomicLong =
        lastSuccess.computeIfAbsent(jobName) { name ->
            val seconds = AtomicLong(runs.lastSucceededAt(name)?.epochSecond ?: 0)
            Gauge.builder("app.job.last.success", seconds) { it.get().toDouble() }.tag("job", name).baseUnit("seconds").register(meters)
            seconds
        }

    private class Outcome(val status: JobStatus, val detail: String?, val cause: Throwable?)

    private companion object { const val MAX_ERROR_LENGTH = 2000 }
}
```

**`platform/jobs/JobScheduler.kt`**

```kotlin
package {{pkg}}.platform.jobs

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.SchedulingConfigurer
import org.springframework.scheduling.config.CronTask
import org.springframework.scheduling.config.FixedDelayTask
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import org.springframework.scheduling.support.CronTrigger
import java.time.Clock

/** The only place a trigger is registered: every ScheduledJob bean, run through JobRunner. Off with app.jobs.enabled=false. */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = ["app.jobs.enabled"], havingValue = "true", matchIfMissing = true)
class JobScheduler(private val jobs: List<ScheduledJob>, private val runner: JobRunner, private val clock: Clock) : SchedulingConfigurer {

    override fun configureTasks(registrar: ScheduledTaskRegistrar) {
        val duplicates = jobs.groupBy { it.name }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "ScheduledJob names must be unique, repeated: $duplicates" }
        jobs.forEach { job ->
            runner.track(job)
            val run = Runnable { runner.run(job) }
            when (val schedule = job.schedule) {
                is JobSchedule.Cron -> registrar.addCronTask(CronTask(run, CronTrigger(schedule.expression, clock.zone)))
                is JobSchedule.FixedDelay -> registrar.addFixedDelayTask(FixedDelayTask(run, schedule.delay, schedule.delay))
            }
        }
    }
}
```

`spring.threads.virtual.enabled: true` (§3) makes Boot's scheduler start each run on a virtual thread, so a slow job never delays another job's trigger.

### Retrying work from the database

Work that can fail is not retried in memory. It is a row in the module's own table that records where it stands, and a job works through the due rows:

| Column | Meaning |
|---|---|
| `status` | `PENDING` (to do, or to retry), then exactly one terminal state: done (`SENT`, `DELIVERED`, ...) or `FAILED` |
| `attempts` | attempts made so far |
| `next_attempt_at` | the earliest time the next attempt may run; the job selects `status = 'PENDING' AND next_attempt_at <= now` |
| `last_error` | why the last attempt failed |

After a failed attempt the job either sets `next_attempt_at = now + backoff(attempts)` and leaves the row `PENDING`, or, when the attempts are used up, sets `FAILED` and alerts through `RetryAlerts`. A `FAILED` row stays for an operator: fix the cause, then set it back to `PENDING` with `attempts = 0` to retry it.

**`platform/jobs/RetryPolicy.kt · platform/jobs/RetryAlerts.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.Duration
import kotlin.math.min
import kotlin.math.pow

/** Exponential backoff with a cap and a bounded number of attempts. */
data class RetryPolicy(val maxAttempts: Int, val firstDelay: Duration, val multiplier: Double, val maxDelay: Duration) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(multiplier >= 1.0) { "multiplier must be at least 1" }
    }

    /** How long to wait after attempt number [attemptsMade] failed, or null when that was the last attempt. */
    fun delayAfter(attemptsMade: Int): Duration? {
        if (attemptsMade >= maxAttempts) return null
        val millis = firstDelay.toMillis() * multiplier.pow(attemptsMade - 1)
        return Duration.ofMillis(min(millis, maxDelay.toMillis().toDouble()).toLong())
    }
}

/** A retried piece of work has used its last attempt: ERROR log plus app_retry_exhausted_total{kind}. */
@Component
class RetryAlerts(private val meters: MeterRegistry) {
    private val log = LoggerFactory.getLogger(RetryAlerts::class.java)

    fun exhausted(kind: String, id: Any, attempts: Int, cause: Throwable) {
        meters.counter("app.retry.exhausted", "kind", kind).increment()
        log.error("{} {} failed for good after {} attempts", kind, id, attempts, cause)
    }
}
```

### Example: the welcome email

`AccountService.create` (§6) writes a `welcome_emails` row in the same transaction as the account, so the email is queued exactly when the account exists. Its primary key is the account id, so writing it twice changes nothing. When another module owns the reaction, its `@ApplicationModuleListener` writes the row instead (§7).

**`V202608280011__account.sql — the module's table and its retry table`**

```sql
CREATE TABLE accounts (
    id           uuid PRIMARY KEY,
    email        text NOT NULL UNIQUE,
    display_name text NOT NULL,
    status       text NOT NULL CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    created_by   text NOT NULL,             -- the AppPrincipal subject that created it
    created_at   timestamptz NOT NULL,
    updated_at   timestamptz NOT NULL,
    version      bigint NOT NULL DEFAULT 0
);
CREATE INDEX accounts_keyset ON accounts (created_at, id);

CREATE TABLE welcome_emails (
    account_id      uuid PRIMARY KEY REFERENCES accounts (id),
    email           text NOT NULL,
    status          text NOT NULL CHECK (status IN ('PENDING', 'SENT', 'FAILED')),
    attempts        int NOT NULL DEFAULT 0,
    next_attempt_at timestamptz NOT NULL,
    last_error      text,
    created_at      timestamptz NOT NULL,
    updated_at      timestamptz NOT NULL
);
CREATE INDEX welcome_emails_due ON welcome_emails (next_attempt_at) WHERE status = 'PENDING';
```

**`account/internal/WelcomeEmailRepository.kt`**

```kotlin
package {{pkg}}.account.internal

import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.platform.generated.jooq.tables.references.WELCOME_EMAILS

enum class WelcomeEmailStatus { PENDING, SENT, FAILED }

data class WelcomeEmail(val accountId: UUID, val email: String, val attempts: Int)

@Repository
class WelcomeEmailRepository(private val dsl: DSLContext) {

    fun queue(accountId: UUID, email: String, now: Instant) {
        dsl.insertInto(WELCOME_EMAILS)
            .set(WELCOME_EMAILS.ACCOUNT_ID, accountId).set(WELCOME_EMAILS.EMAIL, email)
            .set(WELCOME_EMAILS.STATUS, WelcomeEmailStatus.PENDING.name).set(WELCOME_EMAILS.NEXT_ATTEMPT_AT, now.toDb())
            .set(WELCOME_EMAILS.CREATED_AT, now.toDb()).set(WELCOME_EMAILS.UPDATED_AT, now.toDb())
            .onConflictDoNothing()
            .execute()
    }

    fun due(now: Instant, limit: Int): List<WelcomeEmail> =
        dsl.selectFrom(WELCOME_EMAILS)
            .where(WELCOME_EMAILS.STATUS.eq(WelcomeEmailStatus.PENDING.name)).and(WELCOME_EMAILS.NEXT_ATTEMPT_AT.le(now.toDb()))
            .orderBy(WELCOME_EMAILS.NEXT_ATTEMPT_AT).limit(limit)
            .fetch { WelcomeEmail(it.accountId, it.email, checkNotNull(it.attempts)) }   // DEFAULT 0: nullable in the record

    /** Records one attempt. Guarded by the attempt count read before it, so a stale writer changes nothing. */
    fun recordAttempt(email: WelcomeEmail, status: WelcomeEmailStatus, nextAttemptAt: Instant?, error: String?, now: Instant) {
        var update = dsl.update(WELCOME_EMAILS)
            .set(WELCOME_EMAILS.STATUS, status.name).set(WELCOME_EMAILS.ATTEMPTS, email.attempts + 1)
            .set(WELCOME_EMAILS.LAST_ERROR, error).set(WELCOME_EMAILS.UPDATED_AT, now.toDb())
        if (nextAttemptAt != null) update = update.set(WELCOME_EMAILS.NEXT_ATTEMPT_AT, nextAttemptAt.toDb())
        update.where(WELCOME_EMAILS.ACCOUNT_ID.eq(email.accountId)).and(WELCOME_EMAILS.ATTEMPTS.eq(email.attempts)).execute()
    }

    private fun Instant.toDb(): OffsetDateTime = atOffset(ZoneOffset.UTC)
}
```

**`account/internal/SendWelcomeEmailsJob.kt`**

```kotlin
package {{pkg}}.account.internal

import java.time.Clock
import java.time.Duration
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.RetryAlerts
import {{pkg}}.platform.jobs.RetryPolicy
import {{pkg}}.platform.jobs.ScheduledJob
import {{pkg}}.platform.mail.MailDeliveryException
import {{pkg}}.platform.mail.Mailer

class SendWelcomeEmailsJob(
    private val emails: WelcomeEmailRepository,
    private val mailer: Mailer,
    private val alerts: RetryAlerts,
    private val clock: Clock,
) : ScheduledJob {
    override val name = "account.send-welcome-emails"
    override val schedule = JobSchedule.FixedDelay(Duration.ofSeconds(30))
    override val timeout: Duration = Duration.ofMinutes(2)

    override fun run(context: JobContext) {
        for (email in emails.due(clock.instant(), BATCH)) {
            context.checkDeadline()
            send(email)
        }
    }

    private fun send(email: WelcomeEmail) {
        val attemptsMade = email.attempts + 1
        try {
            // the provider deduplicates on the key: a crash between sending and recording never sends twice
            mailer.send(to = email.email, template = "welcome", idempotencyKey = "welcome-${email.accountId}")
            emails.recordAttempt(email, WelcomeEmailStatus.SENT, null, null, clock.instant())
        } catch (e: MailDeliveryException) {   // retryable; anything else fails this run and the row is retried next run
            val delay = RETRY.delayAfter(attemptsMade)
            if (delay == null) {
                emails.recordAttempt(email, WelcomeEmailStatus.FAILED, null, e.message, clock.instant())
                alerts.exhausted(name, email.accountId, attemptsMade, e)
            } else {
                emails.recordAttempt(email, WelcomeEmailStatus.PENDING, clock.instant().plus(delay), e.message, clock.instant())
            }
        }
    }

    companion object {
        const val BATCH = 100
        val RETRY = RetryPolicy(maxAttempts = 6, firstDelay = Duration.ofSeconds(30), multiplier = 4.0, maxDelay = Duration.ofHours(6))
    }
}
```

**`account/internal/AccountJobsConfiguration.kt`**

```kotlin
package {{pkg}}.account.internal

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import {{pkg}}.platform.jobs.RetryAlerts
import {{pkg}}.platform.jobs.ScheduledJob
import {{pkg}}.platform.mail.Mailer

@Configuration
class AccountJobsConfiguration {
    @Bean fun sendWelcomeEmails(emails: WelcomeEmailRepository, mailer: Mailer, alerts: RetryAlerts, clock: Clock): ScheduledJob =
        SendWelcomeEmailsJob(emails, mailer, alerts, clock)
}
```

**`platform/mail/Mailer.kt — the port; its implementation is an adapter for the chosen provider`**

```kotlin
package {{pkg}}.platform.mail

/** Sends one templated email. Every call has a timeout; the provider deduplicates on [idempotencyKey]. */
interface Mailer {
    /** @throws MailDeliveryException when the provider refuses the message or cannot be reached. */
    fun send(to: String, template: String, idempotencyKey: String)
}

class MailDeliveryException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)
```

**`platform/mail/LoggingMailer.kt — local and test profiles only; a deployed environment declares the provider's adapter`**

```kotlin
package {{pkg}}.platform.mail

import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/** Stand-in for the provider adapter where no provider is configured: logs instead of sending. */
@Component
@Profile("local", "test")
class LoggingMailer : Mailer {
    private val log = LoggerFactory.getLogger(LoggingMailer::class.java)

    override fun send(to: String, template: String, idempotencyKey: String) {
        log.info("not sending {} mail {}: no mail provider in this profile", template, idempotencyKey)
    }
}
```

Without a `Mailer` bean the context does not start, so every deployed profile needs the provider's adapter (with a timeout on its HTTP client) as a `@Component` of its own.

**`billing/internal/NightlyInvoiceJob.kt — a calendar job, same class-plus-config rule`**

```kotlin
package {{pkg}}.billing.internal

import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import {{pkg}}.platform.jobs.JobContext
import {{pkg}}.platform.jobs.JobSchedule
import {{pkg}}.platform.jobs.ScheduledJob

class NightlyInvoiceJob(private val invoices: InvoiceService, private val clock: Clock) : ScheduledJob {
    override val name = "billing.nightly-invoice"          // stable forever; renaming loses its job_run history
    override val schedule = JobSchedule.Cron("0 0 2 * * *") // 02:00 in platform.clock.zone
    override val timeout: Duration = Duration.ofMinutes(30)

    // issueFor(day) issues only what is not yet issued for that day, so a rerun after a timeout or crash finishes the job
    override fun run(context: JobContext) = invoices.issueFor(LocalDate.now(clock).minusDays(1), context::checkDeadline)
}

// in BillingJobsConfiguration:  @Bean fun nightlyInvoice(s: InvoiceService, c: Clock): ScheduledJob = NightlyInvoiceJob(s, c)
```

| Choice | Value to use |
|---|---|
| schedule | `FixedDelay` for draining due rows (30 s – 5 min); `Cron` for calendar work, in `platform.clock.zone` |
| timeout | at least 2× the run's p99 and well under the interval; the job calls `checkDeadline()` between batches |
| batch | bounded (≤ 100 outbound calls, ≤ 1000 rows); the next run picks up the rest |
| idempotency | select work by state, guard updates by what you read, give outbound calls an idempotency key, upsert rather than insert |
| retry policy | one `RetryPolicy` per kind of work; outbound calls: `maxAttempts` 5–8, `firstDelay` 30 s, `multiplier` 4, `maxDelay` ≤ 6 h |
| connections | each running job holds one extra pool connection for its lock; size `maximum-pool-size` for request load + concurrently running jobs |

Session-pooling proxies are fine. A transaction-pooling proxy (PgBouncer in `transaction` mode) also keeps the lock, because the runner holds a transaction open for the whole run; do not set `idle_in_transaction_session_timeout` below the longest job timeout.

### Alerts

**`Prometheus rules (in the monitoring stack, not in this repository)`**

```yaml
groups:
  - name: {{name}}-background-work
    rules:
      - alert: JobRunFailed
        expr: increase(app_job_runs_total{outcome=~"failed|timed_out"}[15m]) > 0
      - alert: JobNotSucceeding          # one rule per job: about 3x its interval
        expr: time() - app_job_last_success_seconds{job="account.send-welcome-emails"} > 300
      - alert: RetryExhausted
        expr: increase(app_retry_exhausted_total[15m]) > 0
      - alert: EventPublicationAbandoned
        expr: app_events_abandoned > 0
```

`job_run` answers "what ran, where, and how did it end" for any incident: `SELECT job_name, node_id, status, started_at, finished_at, error FROM job_run ORDER BY started_at DESC LIMIT 50`. It grows by one row per run, about 2,900 a day for a 30-second job: prune it with a `Cron` job of the same shape that deletes finished rows older than 90 days in batches.

## 09. Tests

**`test/.../IntegrationTest.kt — base for every Spring test`**

```kotlin
package {{pkg}}

import hu.gergoimre.platform.observability.test.MutableClock
import hu.gergoimre.platform.security.edge.LocalTokenMinter
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.testcontainers.postgresql.PostgreSQLContainer
import {{pkg}}.platform.jobs.JobRunner
import {{pkg}}.platform.jobs.JobStatus
import {{pkg}}.platform.jobs.ScheduledJob

@SpringBootTest(properties = ["spring.flyway.enabled=true"])
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(IntegrationTest.TestClock::class)   // a nested @TestConfiguration in an ABSTRACT base is never auto-detected
@Suppress("UnnecessaryAbstractClass") // abstract so JUnit never runs the base itself
abstract class IntegrationTest {
    @Autowired lateinit var mvc: MockMvcTester
    @Autowired lateinit var clock: MutableClock
    @Autowired lateinit var minter: LocalTokenMinter
    @Autowired lateinit var jobs: JobRunner

    fun bearer(email: String) = "Bearer ${minter.mintForHuman(email)}"

    /** Runs a job exactly as the scheduler would (lock, job_run row, timeout), but now. */
    fun runJob(job: ScheduledJob): JobStatus? = jobs.run(job)

    @TestConfiguration
    class TestClock { @Bean @Primary fun mutableClock(): MutableClock = MutableClock() }

    companion object {
        // One container for the whole test JVM, started here rather than by @Testcontainers/@Container:
        // those stop it after each test class, while Spring's cached context still points at it.
        @ServiceConnection @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:18-alpine")
            .withUsername("app_owner").withPassword("app_owner")
            .apply { start() }
    }
}
```

Use unique subjects per test (`"admin-${UUID.randomUUID()}@test"`); reusing fixed subjects across tests makes tenant resolution flaky. Test users are inserted by each test through the repository (`grantRole`) — never through `spring-security-test`'s `jwt()`, which bypasses the library's converter and `PrincipalDirectory`. `app.jobs.enabled: false` (§3) keeps the scheduler off in tests, so a job only runs when a test calls `runJob`.

**`test/.../ArchitectureTest.kt`**

```kotlin
package {{pkg}}

import hu.gergoimre.platform.security.test.PlatformSecurityArchRules
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.springframework.context.annotation.Profile
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

@AnalyzeClasses(packagesOf = [{{App}}Application::class], importOptions = [ImportOption.DoNotIncludeTests::class])
class ArchitectureTest {
    @ArchTest val jwtStaysAtTheEdge: ArchRule = PlatformSecurityArchRules.jwtStaysAtTheEdge
    @ArchTest val noRawPreAuthorize: ArchRule = PlatformSecurityArchRules.noRawPreAuthorize

    @ArchTest val noSystemClock: ArchRule = noClasses().should().callMethod(Instant::class.java, "now")
        .orShould().callMethod(LocalDate::class.java, "now").orShould().callMethod(LocalDateTime::class.java, "now")
        .orShould().callMethod(OffsetDateTime::class.java, "now").orShould().callMethod(ZonedDateTime::class.java, "now")
        .orShould().callMethod(System::class.java, "currentTimeMillis").orShould().callMethod(Clock::class.java, "systemUTC")
        .orShould().callMethod(Clock::class.java, "systemDefaultZone")
        .because("time comes from the injected Clock")

    @ArchTest val sqlOnlyInRepositories: ArchRule = noClasses()
        .that().resideOutsideOfPackages("..internal..", "..platform..", "..generated..")
        .should().dependOnClassesThat().resideInAPackage("org.jooq..")

    @ArchTest val schedulingOnlyInPlatformJobs: ArchRule = noClasses().that().resideOutsideOfPackage("..platform.jobs..")
        .should().dependOnClassesThat().resideInAnyPackage("org.springframework.scheduling..")
        .because("background work is a ScheduledJob run by JobRunner (§8)")

    @ArchTest val controllersInWeb: ArchRule = classes().that().areAnnotatedWith(RestController::class.java)
        .and().areNotAnnotatedWith(Profile::class.java)   // DevTokenController
        .should().resideInAPackage("..web..")
}
```

**`test/.../ModularityTest.kt · GateAlignmentTest.kt · SecurityCoverageTest.kt`**

```kotlin
class ModularityTest {
    private val modules = org.springframework.modulith.core.ApplicationModules.of({{App}}Application::class.java)
    @Test fun `modules respect boundaries`() { modules.verify() }
    @Test fun `document`() { org.springframework.modulith.docs.Documenter(modules).writeDocumentation() }
}

/** The detekt ForbiddenMethodCall list and the ArchUnit noSystemClock rule must name the same methods. */
class GateAlignmentTest {
    @Test fun `detekt and archunit forbid the same clock calls`() {
        val yaml = File("config/detekt/detekt.yml").readText()
        listOf(
            "java.time.Instant.now()", "java.time.LocalDate.now()", "java.time.LocalDateTime.now()", "java.time.OffsetDateTime.now()",
            "java.time.ZonedDateTime.now()", "java.lang.System.currentTimeMillis()", "java.time.Clock.systemUTC()",
            "java.time.Clock.systemDefaultZone()",
        ).forEach { yaml shouldContain it }
    }
}

/** Every request-mapped handler outside the dev-token paths and actuator carries @HasAuthority. */
class SecurityCoverageTest : IntegrationTest() {
    @Autowired lateinit var mapping: org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
    @Test fun `every endpoint is authorized`() {
        val unguarded = mapping.handlerMethods.filter { (info, m) ->
            info.pathPatternsCondition!!.patternValues.none { it.startsWith("/dev/") || it.startsWith("/error") } &&
            m.getMethodAnnotation(HasAuthority::class.java) == null && m.beanType.getAnnotation(HasAuthority::class.java) == null
        }
        unguarded.shouldBeEmpty()
    }
}
```

**`test/.../account/AccountApiTest.kt — the shape of every endpoint test`**

```kotlin
class AccountApiTest : IntegrationTest() {
    @Autowired lateinit var repository: AccountRepository

    @BeforeEach fun user() = repository.grantRole("admin@test", "admin")

    @Test fun `create returns 201 and replays on the same idempotency key`() {
        val key = UUID.randomUUID().toString()
        val first = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("admin@test")).header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"a@x.io","displayName":"A"}""").exchange()
        first.assertThat().hasStatus(201)
        val replay = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("admin@test")).header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"a@x.io","displayName":"A"}""").exchange()
        replay.assertThat().hasStatus(201).bodyJson().isEqualTo(first.response.contentAsString)
    }

    @Test fun `member cannot create`() {
        repository.grantRole("m@test", "member")
        mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("m@test")).header("Idempotency-Key", "k")
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"b@x.io","displayName":"B"}""").exchange()
            .assertThat().hasStatus(403).bodyJson().extractingPath("$.code").isEqualTo("auth.forbidden")
    }

    @Test fun `unknown id is a problem detail`() {
        mvc.get().uri("/api/v1/accounts/${UUID.randomUUID()}").header("Authorization", bearer("admin@test")).exchange()
            .assertThat().hasStatus(404).bodyJson().extractingPath("$.code").isEqualTo("account.not_found")
    }

    @Test fun `rename needs the current ETag in If-Match`() {
        val id = create("r-${UUID.randomUUID()}@x.io")
        val etag = mvc.get().uri("/api/v1/accounts/$id").header("Authorization", bearer("admin@test")).exchange()
            .response.getHeader("ETag")!!
        fun rename(ifMatch: String?) = mvc.patch().uri("/api/v1/accounts/$id").header("Authorization", bearer("admin@test"))
            .apply { if (ifMatch != null) header("If-Match", ifMatch) }
            .contentType(MediaType.APPLICATION_JSON).content("""{"displayName":"B"}""").exchange()

        rename(null).assertThat().hasStatus(428)
        rename(etag).assertThat().hasStatus(200).bodyJson().extractingPath("$.displayName").isEqualTo("B")
        rename(etag).assertThat().hasStatus(409)   // the first rename moved the version on
    }

    @Test fun `lists accounts a page at a time`() {
        repeat(3) { create("p-${UUID.randomUUID()}@x.io") }
        val first = mvc.get().uri("/api/v1/accounts?size=2").header("Authorization", bearer("admin@test")).exchange()
        first.assertThat().hasStatus(200).bodyJson().extractingPath("$.items.length()").isEqualTo(2)
        val cursor = JsonPath.read<String>(first.response.contentAsString, "$.nextCursor")
        mvc.get().uri("/api/v1/accounts?size=2&cursor={cursor}", cursor).header("Authorization", bearer("admin@test")).exchange()
            .assertThat().hasStatus(200)
        mvc.get().uri("/api/v1/accounts?cursor=tampered").header("Authorization", bearer("admin@test")).exchange()
            .assertThat().hasStatus(400).bodyJson().extractingPath("$.code").isEqualTo("paging.invalid_cursor")
    }

    private fun create(email: String): String {
        val response = mvc.post().uri("/api/v1/accounts").header("Authorization", bearer("admin@test"))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON).content("""{"email":"$email","displayName":"A"}""").exchange()
        return JsonPath.read(response.response.contentAsString, "$.id")
    }
}
```

**`test/.../account/SendWelcomeEmailsJobTest.kt — the shape of every retry test`**

```kotlin
class SendWelcomeEmailsJobTest : IntegrationTest() {
    @Autowired lateinit var accounts: AccountService
    @Autowired lateinit var emails: WelcomeEmailRepository
    @Autowired lateinit var alerts: RetryAlerts
    @Autowired lateinit var dsl: DSLContext

    @Test fun `a send that keeps failing backs off, then ends FAILED after the last attempt`() {
        val mailer = mockk<Mailer> { every { send(any(), any(), any()) } throws MailDeliveryException("provider down") }
        val job = SendWelcomeEmailsJob(emails, mailer, alerts, clock)
        val address = "welcome-${UUID.randomUUID()}@test"
        val account = accounts.create(address, "W", createdBy = "test")

        runJob(job) shouldBe JobStatus.SUCCEEDED   // the run succeeds; the send failed and waits 30 s
        runJob(job)                                // not due yet
        verify(exactly = 1) { mailer.send(address, any(), any()) }

        val retry = SendWelcomeEmailsJob.RETRY
        for (attempt in 1 until retry.maxAttempts) {
            clock.advance(retry.delayAfter(attempt)!!)
            runJob(job)
        }
        verify(exactly = retry.maxAttempts) { mailer.send(address, any(), any()) }
        dsl.fetchValue(WELCOME_EMAILS.STATUS, WELCOME_EMAILS.ACCOUNT_ID.eq(account.id)) shouldBe "FAILED"
    }
}
```

The library emits `auth.unauthorized` (401) and `auth.forbidden` (403). Job logic is tested either by calling `job.run(JobContext(deadline, clock))` directly or, for the whole path (lock, `job_run` row, outcome), through `runJob`. Backoff is driven with `clock.advance(...)`: a row is only due once `next_attempt_at` has passed on the injected clock. Time-dependent logic is tested with `clock.fixedAt(...)` / `clock.advance(...)`.

The project owns `JobRunner`, `JobScheduler` and the publication archive mover, so it tests them like any other code:

**`test/.../platform/jobs/JobRunnerTest.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import javax.sql.DataSource
import {{pkg}}.IntegrationTest
import {{pkg}}.platform.generated.jooq.tables.references.JOB_RUN

class JobRunnerTest : IntegrationTest() {
    @Autowired lateinit var dsl: DSLContext
    @Autowired lateinit var dataSource: DataSource
    @Autowired lateinit var runs: JobRunRepository

    @Test fun `a run that returns is recorded SUCCEEDED`() {
        val job = job { }
        runJob(job) shouldBe JobStatus.SUCCEEDED
        statusesOf(job) shouldBe listOf("SUCCEEDED")
    }

    @Test fun `a run that throws is recorded FAILED with its error`() {
        val job = job { error("boom") }
        runJob(job) shouldBe JobStatus.FAILED
        dsl.fetchValue(JOB_RUN.ERROR, JOB_RUN.JOB_NAME.eq(job.name))!! shouldContain "boom"
    }

    @Test fun `a run past its timeout is interrupted and recorded TIMED_OUT`() {
        val job = job(timeout = Duration.ofMillis(200)) { CountDownLatch(1).await() }   // blocks until interrupted
        runJob(job) shouldBe JobStatus.TIMED_OUT
    }

    @Test fun `checkDeadline ends a run that is out of time`() {
        val job = job { context ->
            clock.advance(Duration.ofMinutes(1))
            context.checkDeadline()
        }
        runJob(job) shouldBe JobStatus.TIMED_OUT
    }

    @Test fun `a run is skipped while another instance holds the job's lock`() {
        val job = job { }
        dataSource.connection.use { other ->
            other.autoCommit = false
            runs.tryLock(other, job.name) shouldBe true
            runJob(job) shouldBe null
            other.rollback()
        }
        runJob(job) shouldBe JobStatus.SUCCEEDED
    }

    @Test fun `a RUNNING row left by a dead process becomes ABORTED`() {
        val job = job { }
        runs.start(UUID.randomUUID(), job.name, "dead-node", clock.instant(), clock.instant().plus(job.timeout))
        runJob(job) shouldBe JobStatus.SUCCEEDED
        statusesOf(job).sorted() shouldBe listOf("ABORTED", "SUCCEEDED")
    }

    private fun statusesOf(job: ScheduledJob) = dsl.fetchValues(JOB_RUN.STATUS, JOB_RUN.JOB_NAME.eq(job.name)).filterNotNull()

    private fun job(timeout: Duration = Duration.ofSeconds(5), body: (JobContext) -> Unit): ScheduledJob {
        val jobName = "test.${UUID.randomUUID()}"
        return object : ScheduledJob {
            override val name = jobName
            override val schedule = JobSchedule.FixedDelay(Duration.ofMinutes(1))
            override val timeout = timeout
            override fun run(context: JobContext) = body(context)
        }
    }
}
```

**`test/.../platform/jobs/JobSchedulerTest.kt`**

```kotlin
package {{pkg}}.platform.jobs

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.scheduling.config.ScheduledTaskRegistrar
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

class JobSchedulerTest {
    private val runner = mockk<JobRunner>(relaxed = true)
    private val clock = Clock.fixed(Instant.EPOCH, ZoneId.of("Europe/Budapest"))

    @Test fun `every job gets its trigger, and the trigger runs it through JobRunner`() {
        val nightly = job("a.nightly", JobSchedule.Cron("0 0 2 * * *"))
        val drain = job("a.drain", JobSchedule.FixedDelay(Duration.ofSeconds(30)))
        val registrar = ScheduledTaskRegistrar()

        JobScheduler(listOf(nightly, drain), runner, clock).configureTasks(registrar)

        registrar.cronTaskList.single().expression shouldBe "0 0 2 * * *"
        registrar.fixedDelayTaskList.single().intervalDuration shouldBe Duration.ofSeconds(30)
        registrar.fixedDelayTaskList.single().runnable.run()
        verify { runner.track(nightly); runner.track(drain); runner.run(drain) }
    }

    @Test fun `two jobs with the same name are refused at startup`() {
        val jobs = listOf(job("a.same", JobSchedule.Cron("0 0 2 * * *")), job("a.same", JobSchedule.Cron("0 0 3 * * *")))
        shouldThrow<IllegalArgumentException> { JobScheduler(jobs, runner, clock).configureTasks(ScheduledTaskRegistrar()) }
    }

    private fun job(jobName: String, jobSchedule: JobSchedule) = object : ScheduledJob {
        override val name = jobName
        override val schedule = jobSchedule
        override val timeout: Duration = Duration.ofMinutes(1)
        override fun run(context: JobContext) = Unit
    }
}
```

**`test/.../platform/events/ColdStoreArchivedPublicationsJobTest.kt`**

```kotlin
package {{pkg}}.platform.events

import io.kotest.matchers.shouldBe
import org.jooq.DSLContext
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import {{pkg}}.IntegrationTest
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_ARCHIVE
import {{pkg}}.platform.generated.jooq.tables.references.EVENT_PUBLICATION_COLD
import {{pkg}}.platform.jobs.JobStatus

class ColdStoreArchivedPublicationsJobTest : IntegrationTest() {
    @Autowired lateinit var dsl: DSLContext
    @Autowired lateinit var archive: PublicationArchiveRepository

    @Test fun `moves completed publications older than 30 days to the cold table, and nothing else`() {
        val monthAgo = clock.instant().minus(Duration.ofDays(31))
        val completed = archived("COMPLETED", monthAgo)
        val abandoned = archived("ABANDONED", monthAgo)
        val recent = archived("COMPLETED", clock.instant())

        runJob(ColdStoreArchivedPublicationsJob(archive, clock)) shouldBe JobStatus.SUCCEEDED

        dsl.fetchExists(EVENT_PUBLICATION_COLD, EVENT_PUBLICATION_COLD.ID.eq(completed)) shouldBe true
        stillArchived(completed) shouldBe false
        stillArchived(abandoned) shouldBe true
        stillArchived(recent) shouldBe true
    }

    private fun stillArchived(id: UUID) = dsl.fetchExists(EVENT_PUBLICATION_ARCHIVE, EVENT_PUBLICATION_ARCHIVE.ID.eq(id))

    private fun archived(status: String, completedAt: Instant): UUID {
        val id = UUID.randomUUID()
        val at = completedAt.atOffset(ZoneOffset.UTC)
        dsl.insertInto(EVENT_PUBLICATION_ARCHIVE)
            .set(EVENT_PUBLICATION_ARCHIVE.ID, id).set(EVENT_PUBLICATION_ARCHIVE.LISTENER_ID, "test.listener")
            .set(EVENT_PUBLICATION_ARCHIVE.EVENT_TYPE, "test.Event").set(EVENT_PUBLICATION_ARCHIVE.SERIALIZED_EVENT, "{}")
            .set(EVENT_PUBLICATION_ARCHIVE.PUBLICATION_DATE, at).set(EVENT_PUBLICATION_ARCHIVE.COMPLETION_DATE, at)
            .set(EVENT_PUBLICATION_ARCHIVE.STATUS, status)
            .execute()
        return id
    }
}
```

## 10. CI

**`.github/workflows/ci.yml`**

```yaml
name: ci
on: { pull_request: {}, push: { branches: [main] } }
permissions: { contents: read, packages: read }
concurrency: { group: ci-${{ github.ref }}, cancel-in-progress: true }
jobs:
  build:
    runs-on: ubuntu-latest
    services:
      codegen:
        image: postgres:18-alpine
        env: { POSTGRES_DB: codegen, POSTGRES_USER: codegen, POSTGRES_PASSWORD: codegen }
        ports: ["5433:5432"]
        options: --health-cmd "pg_isready -U codegen" --health-interval 5s --health-retries 10
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: "25" }
      - uses: gradle/actions/setup-gradle@v4
        with: { dependency-graph: generate-and-submit, cache-read-only: ${{ github.ref != 'refs/heads/main' }} }
      - uses: gitleaks/gitleaks-action@v2
        env: { GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }} }
      - run: ./gradlew check koverVerify --no-daemon --stacktrace
        env: { GITHUB_ACTOR: ${{ github.actor }}, GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }} }
      - uses: actions/upload-artifact@v4
        if: always()
        with: { name: reports, path: "**/build/reports/**" }
```

Commit Gradle dependency locking: run `./gradlew dependencies --write-locks` once and enable `dependencyLocking { lockAllConfigurations() }` in `app.kotlin-conventions`. Dependabot config: weekly `gradle` and `github-actions` updates, grouped. The kover minimum only ever goes up: each PR that raises coverage bumps `minBound`.

## 11. Run locally

**`compose.yaml`**

```yaml
services:
  db:
    image: postgres:18-alpine
    environment: { POSTGRES_DB: {{name}}, POSTGRES_USER: app_owner, POSTGRES_PASSWORD: app_owner }
    ports: ["5432:5432"]
    volumes: [dbdata:/var/lib/postgresql]   # 18+ keeps its data under /var/lib/postgresql/18/docker: mount the parent
    # over TCP: the image's first-start init server listens on the socket only, so this stays unhealthy until the real server is up
    healthcheck: { test: ["CMD", "pg_isready", "-h", "localhost", "-U", "app_owner"], interval: 2s, retries: 30 }
  codegen:
    image: postgres:18-alpine
    environment: { POSTGRES_DB: codegen, POSTGRES_USER: codegen, POSTGRES_PASSWORD: codegen }
    ports: ["5433:5432"]
    tmpfs: [/var/lib/postgresql]
    healthcheck: { test: ["CMD", "pg_isready", "-h", "localhost", "-U", "codegen"], interval: 2s, retries: 30 }
volumes: { dbdata: {} }
```

**`Taskfile.yml`**

```yaml
version: "3"
tasks:
  up:      { cmds: ["docker compose up -d --wait"] }
  run:     { deps: [up], cmds: ["./gradlew :app:bootRun --args='--spring.profiles.active=local'"] }
  test:    { deps: [up], cmds: ["./gradlew check"] }
  fmt:     { cmds: ["./gradlew spotlessApply"] }
  token:   { cmds: ["curl -s 'localhost:8080/dev/token?email={{.EMAIL}}' | jq -r .token"], vars: { EMAIL: '{{.EMAIL | default "admin@local"}}' } }
  jobs:    { cmds: ["docker compose exec db psql -U app_owner -d {{name}} -c 'SELECT job_name, status, started_at, finished_at, error FROM job_run ORDER BY started_at DESC LIMIT 20'"] }
```

**`Dockerfile`**

```dockerfile
FROM eclipse-temurin:25-jre-alpine AS runtime
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY app/build/libs/app.jar app.jar
USER app
EXPOSE 8080 8081
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseZGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "app.jar"]
```

Deploy order: migration job (§4) → rollout → readiness on `/actuator/health/readiness`. Never run migrations from the app's own startup outside `local`.

## 12. Multi-tenant add-on

Apply only when `{{tenancy}} = multi`. The libraries stay unchanged; everything below is project code.

1. `platform/tenancy/Tenancy.kt`: declare `@JvmInline value class TenantId(val value: UUID)` (spring-platform has no tenant type; its tenancy guide uses the same shape) and add `val AppPrincipal.tenantId: TenantId get() = TenantId(UUID.fromString(requireAttribute("tenant")))`, plus a `CurrentTenant` holder (`ScopedValue` or `ThreadLocal`) with `runWithTenant(id) { }` for code that runs outside a request.
2. Migration `V202608280010__tenancy_principals.sql`: `ALTER TABLE user_roles ADD COLUMN tenant_id uuid NOT NULL; CREATE UNIQUE INDEX user_roles_one_tenant ON user_roles (subject, tenant_id);` (`user_roles` belongs to platform-security's own migrations, so the project alters it in its own migration and never edits the library's) and `tenant_id` on `service_clients` (§4). One subject belongs to one tenant: enforce it with a unique index on `(subject)` if that is the product rule, otherwise `ORDER BY` in the directory query so resolution is deterministic. `JdbcPrincipalDirectory` then sets `attributes = mapOf("tenant" to tenantId.toString())`.
3. Every tenant-scoped table has `tenant_id uuid NOT NULL`, `ENABLE ROW LEVEL SECURITY`, and `CREATE POLICY tenant_isolation ON <t> USING (tenant_id = current_setting('app.tenant_id')::uuid)`. `app_rw` must not be the table owner (owners bypass RLS) — the grants migration already guarantees that.
4. `platform/tenancy/TenantConnectionInterceptor.kt`: a jOOQ `ExecuteListener` bean that, at `executeStart`, runs `SELECT set_config('app.tenant_id', ?, true)` as a bound `PreparedStatement` on the same connection (`SET LOCAL` cannot take a bind parameter, and a plain `Statement` mixes wire protocols with jOOQ's prepared statements and closes them). The tenant comes from `CurrentTenant`, which a request filter fills from the `AppPrincipal`; a tenant-scoped statement with no tenant set throws. **Hard rule, not hygiene: `set_config(..., true)` is transaction-local, so every tenant-scoped database access must run inside an explicit transaction** (`@Transactional(readOnly = true)` on reads included) — outside one, `set_config` and the query are two separate implicit transactions and Postgres discards the setting before the query runs, so the access fails loudly (`unrecognized configuration parameter`, or `invalid input syntax for type uuid: ""` if a prior transaction on the same pooled connection had set and released it — both are the correct failure, do not assert on one specific message). **Never respond to that failure by changing the third argument to `false` (session scope)** — session scope persists across statements, which on a pooled connection leaks one request's tenant into whichever unrelated request borrows that connection next; that is strictly worse than the loud failure it would appear to fix.
5. Anything that runs outside a request carries the tenant explicitly: every retry table (§8) is tenant-scoped like any other (`tenant_id`, RLS), and every cross-module `DomainEvent` payload carries `tenantId: UUID` because a listener has no request context (the listener wraps its work in `runWithTenant`).
6. Jobs have no request context either. A job over tenant-scoped data (a retry job included) never queries across tenants: a `TenantsRepository.allTenantIds()` reads `SELECT DISTINCT tenant_id FROM user_roles` (not RLS-protected) and the job loops `runWithTenant(id) { }` per tenant, calling `context.checkDeadline()` between tenants. `job_run` itself is not tenant-scoped. `app_rw` stays a plain role without `BYPASSRLS`.
7. ArchUnit rule: no `@Repository` outside the modules listed in a `TENANT_SCOPED_MODULES` constant may depend on a tenant-scoped table's generated jOOQ class (ArchUnit cannot see SQL, so the rule is structural); plus a `TenancyTest` that, per tenant-scoped table, proves two tenants see disjoint rows, that a tenant-scoped read issued outside an explicit transaction fails (item 4's hard rule), and that a query with no tenant set throws rather than silently returning nothing (only reachable with the strict `current_setting` in item 3 — never the `missing_ok` form).

## 13. Library reference

Facts verified against spring-platform `v0.10.0`, which publishes sources jars. Anything not listed here is not part of the contract; spring-platform's `docs/reference/api.md` and `docs/reference/configuration.md` have the full signatures and every property.

| Artifact | Provides (auto-configured) | Project must supply |
|---|---|---|
| `platform-core` | `ErrorType{code, status, message}`, `PlatformException(errorType, message = errorType.message, properties, cause)`, `Permission`, `PrincipalKind`, `AppPrincipal`, `Money` (explicit rounding, `split`, `convert` with `ExchangeRate`, JDBC helpers `setMoney`/`getMoney`), `CurrencyCode`, `Cursor`/`CursorCodec`, `DomainEvent`, `deterministicId(namespace, id)`, `Identifier` | — |
| `platform-web` | `Problems`, `ProblemDetailLocalizer`, `FrameworkExceptionHandler`, Jackson defaults, `AppPrincipal` argument resolver, `Idempotency-Key` filter + `JdbcIdempotencyStore` + `IdempotencyKeyPurger`, `ETagSupport`, `MoneyJacksonModule` (`Money` as `{"amount":"…","currency":"…"}`); props `platform.web.idempotency.enabled\|ttl\|purge.*`, `platform.web.json.money.enabled` | `platform.web.schema.management` |
| `platform-security` | `@HasAuthority`, `PermissionSet`, `PermissionRegistry`, JDBC role reader, API chain (default-deny; `api.path-patterns`/`api.public-paths`) + management chain, `SameOriginFilter`, RFC 9457 CORS rejection, edges `cloudflare\|oidc\|composite\|local`, `LocalTokenMinter` bean (local edge), RFC 9457 401/403; props `platform.security.edge\|access.*\|google.*\|cors.*\|csrf.same-origin\|api.*\|local.*\|management.permitted-endpoints` | `PrincipalDirectory` bean, ≥1 `PermissionSet`, `platform.security.edge`, `platform.security.schema.management` |
| `platform-observability` | `Clock` bean (`platform.clock.zone`, default UTC), common tags (`platform.environment`), HTTP SLO buckets, `ObservedAspect` (needs AspectJ), MDC filter with `RequestContextContributor`s; testFixtures `MutableClock` | OTLP endpoint config |

| Type | Signature |
|---|---|
| `PrincipalDirectory` | `findHumanByEmail(email): AppPrincipal?`, `findServiceClient(clientId): AppPrincipal?`; `null` → 403 |
| `LocalTokenMinter` | `mintForHuman(email, ttl = 1h)`, `mintForService(clientId, ttl = 1h)`; issuer/audience from `platform.security.local.issuer\|audience` |
| `ETagSupport` | `toETag(version)`, `requireIfMatch(request, currentVersion, required = false)`: 409 `web.etag.version_mismatch` when stale, 428 `web.etag.if_match_required` when `required` and absent |
| `CursorCodec` | `CursorCodec(currentKey: ByteArray, previousKeys: List<ByteArray> = emptyList())`, `encode(map): Cursor`, `decode(cursor): Map`; a bad cursor is 400 `paging.invalid_cursor` |
| `MutableClock` | `hu.gergoimre.platform.observability.test.MutableClock`: `fixedAt(instant)`, `advance(duration)`, `reset()` |

## 14. Verification

Run in order after generation; every step must pass before the project is considered created.

1. `docker compose up -d --wait` — returns once both databases' health checks pass. Then `./gradlew spotlessApply` once: the code above is written compactly and ktlint lays it out.
2. `./gradlew :app:jooqCodegen` — `psql` resets the codegen DB, Flyway's command line applies the library and app migrations to it, and `build/generated-src/jooq` contains every table from §4, §6 and §8 (including `job_run`, `event_publication`, `event_publication_archive`, `welcome_emails`).
3. `./gradlew spotlessCheck detektMain detektTest` — zero issues.
4. `./gradlew check koverVerify` — Architecture, Modularity, GateAlignment, SecurityCoverage and every module test green; coverage ≥ the configured minimum.
5. `./gradlew :app:bootRun --args='--spring.profiles.active=local'` — boots (an authority missing from every `PermissionSet` would stop it here, named by `PermissionRegistry`); within a minute `task jobs` lists a `SUCCEEDED` run of `account.send-welcome-emails`, and five minutes after boot one of `platform.resubmit-failed-publications`.
6. `curl -s 'localhost:8080/dev/token?email=admin@local'` → token; `POST /api/v1/accounts` without `Idempotency-Key` → 400 `request.idempotency_key_required`; with it → 201; replay → identical 201; `GET` unknown id → 404 with `code=account.not_found`; `PATCH` without `If-Match` → 428; no token → 401 problem.
7. `/actuator/health/readiness` → UP; `/actuator/prometheus` contains `app_job_runs_total`, `app_job_last_success_seconds` and `app_events_abandoned`.
8. Start a second instance on other ports against the same database, with its own `HOSTNAME` → both instances run the jobs (`task jobs` shows both `node_id`s), and no two runs of the same job overlap in time. Each instance keeps its own trigger, so a job can run once per instance per period; that is why every job is idempotent (§8). Kill one instance with `kill -9` during a run → its advisory lock goes with its connection, and the next run of that job, on either instance, marks the orphaned row `ABORTED` and completes the work.
9. Push a branch → CI green on the first run with no manual steps.
