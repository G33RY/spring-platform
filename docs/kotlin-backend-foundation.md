# Kotlin Backend Foundation
Everything needed to generate a new Kotlin / Spring Boot backend on top of **spring-platform** and **durable-tasks**. Every file below is created exactly as shown, with the placeholders in §0 substituted. Nothing here is optional unless it says so.
**Stack:** Kotlin 2.4.10 · Spring Boot 3.5.16 · JDK 25 toolchain · Gradle 9.7 · PostgreSQL 17 · jOOQ 3.20 · Flyway 11 · Spring Modulith 1.4 · spring-platform 0.3.0 · durable-tasks 0.2.0

## 00. Inputs and rules

Collect these before generating anything. They are the only variables in this guide.

| Placeholder | Meaning | Example |
|---|---|---|
| `{{name}}` | artifact and repo name, kebab-case | `acme-backend` |
| `{{pkg}}` | root package | `com.acme.backend` |
| `{{App}}` | application class prefix, PascalCase | `Acme` |
| `{{prefix}}` | authority prefix, short lowercase | `acme` |
| `{{modules}}` | domain module list, each with its entities and operations | `account, billing` |
| `{{edge}}` | `cloudflare` \| `oidc` — production authentication edge (`local` is always used for local/test) | `cloudflare` |
| `{{tenancy}}` | `single` \| `multi` — `multi` adds §12 | `single` |
| `{{ghOwner}}` | GitHub owner of the generated repo | `G33RY` |

### Rules the generated code must follow

- Types that the libraries provide are **imported, never redeclared**: `ErrorType`, `PlatformException`, `Permission`, `AppPrincipal`, `PrincipalKind`, `PermissionSet`, `HasAuthority`, `RequiresIdempotencyKey`, `Problems`, `Clock` bean, `TaskHandler`, `Job`, `NewTask`, `TaskService`, `TenantId` (from durable-tasks), `MutableClock`.
- No `Instant.now()`, `LocalDate.now()`, `System.currentTimeMillis()`, `Clock.systemUTC()` in `src/main`. Time comes from the injected `java.time.Clock` (provided by `platform-observability`). Enforced by detekt and ArchUnit (§2, §9).
- No `@PreAuthorize`/`@PostAuthorize` outside the library; every non-public endpoint carries `@HasAuthority("<authority>")` and every authority string is in a module's permission enum. Enforced at boot by `PermissionRegistry` and by ArchUnit.
- Every mutating `POST` that creates something carries `@RequiresIdempotencyKey`.
- Modules talk through `api/` and events only; `internal/` is closed. Enforced by Spring Modulith.
- SQL lives only in `internal/*Repository.kt` via jOOQ generated code; no string SQL in services or controllers.
- Background work is a durable-tasks handler or job — never `@Scheduled`, `@Async`, or a hand-rolled thread.
- Every task handler is its own class; the `@Configuration` only instantiates it (§8).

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
├── compose.yaml                          local Postgres (§10)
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
        │   ├── platform/                 wiring that the libraries ask the project for (§5)
        │   │   ├── security/JdbcPrincipalDirectory.kt
        │   │   ├── security/PermissionsConfiguration.kt
        │   │   ├── security/DevTokenController.kt
        │   │   ├── web/IdempotencyPurgeJob.kt
        │   │   └── tasks/TasksConfiguration.kt
        │   └── <module>/                 one per {{modules}} (§6)
        │       ├── package-info.kt
        │       ├── api/                  Api interface, its DTOs, and <Module>Error.kt (errors are part of the contract)
        │       ├── <Module>Permission.kt
        │       ├── web/                  controllers, request/response DTOs
        │       ├── internal/             services, repositories, handlers
        │       └── events/               DomainEvents published by this module
        ├── main/resources/
        │   ├── application.yml
        │   ├── application-local.yml
        │   └── db/migration/             §4
        └── test/kotlin/{{pkg}}/
            ├── IntegrationTest.kt        base class (§8)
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
        listOf("durable-tasks", "spring-platform").forEach { repo ->
            maven {
                url = uri("https://maven.pkg.github.com/G33RY/$repo")
                credentials {
                    username = providers.gradleProperty("gpr.user").getOrElse(System.getenv("GITHUB_ACTOR") ?: "")
                    password = providers.gradleProperty("gpr.token").getOrElse(System.getenv("GITHUB_TOKEN") ?: "")
                }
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
kotlin = "2.4.10"          # >= 2.4.0 required: 2.2.x cannot emit JVM 25 bytecode
springBoot = "3.5.16"
springModulith = "1.4.5"
jooq = "3.20.8"
flyway = "11.20.0"
detekt = "1.23.8"
spotless = "8.1.0"
kover = "0.9.9"            # 0.9.3 cannot build its task graph with an includeBuild("build-logic")
archunit = "1.4.1"
kotestAssertions = "6.0.4"
mockk = "1.14.6"
testcontainers = "1.21.3"
postgresql = "42.7.11"     # explicit: the jooqCodegen configuration is outside the Boot BOM
platform = "0.3.0"
durableTasks = "0.2.0"

[libraries]
platform-core          = { module = "com.g33ry.platform:platform-core",          version.ref = "platform" }
platform-web           = { module = "com.g33ry.platform:platform-web",           version.ref = "platform" }
platform-security      = { module = "com.g33ry.platform:platform-security",      version.ref = "platform" }
platform-observability = { module = "com.g33ry.platform:platform-observability", version.ref = "platform" }
durabletasks-bom       = { module = "com.g33ry.durabletasks:durable-tasks-bom",  version.ref = "durableTasks" }
durabletasks-starter   = { module = "com.g33ry.durabletasks:durable-tasks-spring-boot-starter" }
durabletasks-test      = { module = "com.g33ry.durabletasks:durable-tasks-test" }
modulith-bom      = { module = "org.springframework.modulith:spring-modulith-bom", version.ref = "springModulith" }
modulith-starter  = { module = "org.springframework.modulith:spring-modulith-starter-core" }
modulith-jdbc     = { module = "org.springframework.modulith:spring-modulith-starter-jdbc" }
modulith-test     = { module = "org.springframework.modulith:spring-modulith-starter-test" }
jooq              = { module = "org.jooq:jooq", version.ref = "jooq" }
jooq-kotlin       = { module = "org.jooq:jooq-kotlin", version.ref = "jooq" }
flyway-postgres   = { module = "org.flywaydb:flyway-database-postgresql", version.ref = "flyway" }
archunit          = { module = "com.tngtech.archunit:archunit-junit5", version.ref = "archunit" }
kotest-assertions = { module = "io.kotest:kotest-assertions-core", version.ref = "kotestAssertions" }
mockk             = { module = "io.mockk:mockk", version.ref = "mockk" }
testcontainers-postgres = { module = "org.testcontainers:postgresql", version.ref = "testcontainers" }
postgresql        = { module = "org.postgresql:postgresql", version.ref = "postgresql" }
flyway-commandline = { module = "org.flywaydb:flyway-commandline", version.ref = "flyway" }
durabletasks-core  = { module = "com.g33ry.durabletasks:durable-tasks-core" }

[plugins]
kotlin-jvm     = { id = "org.jetbrains.kotlin.jvm", version.ref = "kotlin" }
kotlin-spring  = { id = "org.jetbrains.kotlin.plugin.spring", version.ref = "kotlin" }
spring-boot    = { id = "org.springframework.boot", version.ref = "springBoot" }
jooq-codegen   = { id = "org.jooq.jooq-codegen-gradle", version.ref = "jooq" }
detekt         = { id = "io.gitlab.arturbosch.detekt", version.ref = "detekt" }
spotless       = { id = "com.diffplug.spotless", version.ref = "spotless" }
kover          = { id = "org.jetbrains.kotlinx.kover", version.ref = "kover" }
```

> **Versions** — These exact versions were proven together by generating a full project on 2026-08-29. Pin the latest patch of each minor; do not move Kotlin below 2.4, kover below 0.9.9, or Spring Boot off 3.5 while spring-platform is 0.2.x.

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

kotlin {
    jvmToolchain(25)
    compilerOptions {
        allWarningsAsErrors = true
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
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
    "implementation"(platform(libs.findLibrary("durabletasks-bom").get()))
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

detekt {
    config.setFrom(rootProject.file("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
    autoCorrect = false
}
// No detekt-formatting: spotless/ktlint owns formatting; a second ktlint inside detekt disagrees with it.
tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    jvmTarget = "21"
    exclude("**/generated/**")     // jOOQ output is a source root; exclude it from ALL rules, not just one
}
tasks.withType<io.gitlab.arturbosch.detekt.DetektCreateBaselineTask>().configureEach { jvmTarget = "21" }
// ForbiddenMethodCall needs type resolution: wire detektMain/detektTest into check, not plain detekt.
tasks.named("check") { dependsOn("detektMain", "detektTest") }

spotless {
    kotlin { target("src/**/*.kt"); ktlint("1.7.1"); targetExclude("**/generated/**", "**/package-info.kt") }
    kotlinGradle { ktlint("1.7.1") }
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
    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("io.micrometer:micrometer-registry-prometheus")
    implementation("io.micrometer:micrometer-tracing-bridge-otel")
    implementation("io.opentelemetry:opentelemetry-exporter-otlp")

    implementation(libs.platform.core)
    implementation(libs.platform.web)
    implementation(libs.platform.security)
    implementation(libs.platform.observability)
    implementation(libs.durabletasks.starter)

    implementation(libs.modulith.starter)
    implementation(libs.modulith.jdbc)           // event publication registry (§6)
    implementation(libs.jooq); implementation(libs.jooq.kotlin)
    implementation(libs.flyway.postgres)
    runtimeOnly(libs.postgresql)

    jooqCodegen(libs.postgresql)

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation(libs.modulith.test)
    testImplementation(libs.durabletasks.test)
    testImplementation(testFixtures(libs.platform.observability))   // MutableClock
    testImplementation(testFixtures(libs.platform.security))        // PlatformSecurityArchRules
    testImplementation(libs.archunit); testImplementation(libs.kotest.assertions); testImplementation(libs.mockk)
    testImplementation(libs.testcontainers.postgres)
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
}

// ---- jOOQ codegen against a throwaway Postgres (build-time; nothing generated is committed) ----
// Library schemas come straight from the library jars on a dedicated classpath - never copied.
// Each library runs under its own history table exactly as it does at runtime, then the app's own
// migrations run. (The Flyway Gradle plugin cannot load its Postgres support here; the command-line
// entry point on an explicit classpath can.)
val codegenPort = System.getenv("CODEGEN_PG_PORT") ?: "5433"
val codegenDb = "jdbc:postgresql://localhost:$codegenPort/codegen"
val codegenMigrate: Configuration by configurations.creating
dependencies {
    codegenMigrate(libs.flyway.commandline); codegenMigrate(libs.flyway.postgres); codegenMigrate(libs.postgresql)
    codegenMigrate(libs.platform.web); codegenMigrate(libs.platform.security); codegenMigrate(libs.durabletasks.core)
    codegenMigrate(platform(libs.durabletasks.bom))
}
val schemaOwners = listOf(   // (history table, location) - same pairs the libraries use at runtime
    "durable_tasks_schema_history" to "classpath:durable-tasks/schema",
    "platform_web_schema_history" to "classpath:platform/web/schema",
    "platform_security_schema_history" to "classpath:platform/security/schema",
    "flyway_schema_history" to "filesystem:src/main/resources/db/migration",
)
val resetCodegenDb by tasks.registering(Exec::class) {
    environment("PGPASSWORD", "codegen")
    commandLine("psql", "-h", "localhost", "-p", codegenPort, "-U", "codegen", "-d", "codegen", "-q",
        "-c", "DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
}
val applyCodegenMigrations by tasks.registering {
    dependsOn(resetCodegenDb); inputs.dir("src/main/resources/db/migration")
    doLast {
        schemaOwners.forEach { (table, location) ->
            project.javaexec {
                classpath = codegenMigrate; mainClass = "org.flywaydb.commandline.Main"
                args("-url=$codegenDb", "-user=codegen", "-password=codegen", "-table=$table", "-locations=$location",
                     "-baselineOnMigrate=true", "-baselineVersion=0", "migrate")
            }
        }
    }
}
jooq {
    configuration {
        logging = Logging.WARN
        jdbc { driver = "org.postgresql.Driver"; url = codegenDb; user = "codegen"; password = "codegen" }
        generator {
            name = "org.jooq.codegen.KotlinGenerator"
            database {
                name = "org.jooq.meta.postgres.PostgresDatabase"
                inputSchema = "public"
                excludes = "flyway_schema_history"
            }
            generate { isKotlinNotNullRecordAttributes = true; isKotlinNotNullPojoAttributes = true; isDeprecated = false }
            target { packageName = "{{pkg}}.generated.jooq"; directory = "build/generated-src/jooq" }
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
      - { reason: "durable-tasks owns scheduling", value: "java.lang.Thread.sleep(kotlin.Long)" }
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
    hikari: { maximum-pool-size: 10, connection-timeout: 5000 }
  flyway:
    enabled: true                 # validates only; migrate runs as a job (§4)
    validate-on-migrate: true
    baseline-on-migrate: true     # the libraries' tables exist before the app's first migration; baseline is version 1, below every timestamped app version
    baseline-version: 1
    locations: classpath:db/migration
  jackson:
    default-property-inclusion: non_null
  modulith:
    events:
      republish-outstanding-events-on-restart: true
      completion-mode: archive
  threads.virtual.enabled: true
  mvc.problemdetails.enabled: true

server:
  shutdown: graceful
  forward-headers-strategy: native
  error.include-stacktrace: never

platform:
  environment: ${APP_ENV:prod}
  security:
    edge: {{edge}}
    management.permitted-endpoints: [health, info, prometheus, durabletasks]   # port 8081 is network-restricted
    schema.management: validate
    # block style on purpose: a ${...} placeholder inside a { } flow mapping fails to parse
    access:
      team-domain: ${CF_ACCESS_TEAM_DOMAIN}
      aud-tag: ${CF_ACCESS_AUD}
    cors:
      allowed-origins: ${CORS_ORIGINS}
      allow-credentials: true
  web:
    idempotency: { enabled: true, ttl: 24h }
    schema.management: validate   # libraries own their schema; migrate only in the migrate job (§4)

durable-tasks:
  schema.management: validate
  node-id: ${HOSTNAME:local}
  due-work-interval: 5s
  healer-interval: 30s
  alerting-interval: 1m
  cleanup-interval: 1h
  cleanup-retention: 7d
  default-lease: 60s
  shutdown-timeout: 20s

management:
  server.port: 8081
  endpoints.web.exposure.include: health,info,prometheus,durabletasks
  endpoint.health: { probes.enabled: true, show-details: never }
  tracing.sampling.probability: 1.0        # tail sampling happens in the collector
  otlp.tracing.endpoint: ${OTEL_EXPORTER_OTLP_TRACES_ENDPOINT}   # REQUIRED in prod: an empty endpoint crashes boot; disable via management.tracing.enabled=false instead
  metrics.tags.application: {{name}}

logging:
  structured.format.console: ecs
  level:
    root: INFO
    {{pkg}}: INFO
```

**`app/src/main/resources/application-local.yml`**

```yaml
spring:
  datasource: { url: jdbc:postgresql://localhost:5432/{{name}}, username: app_owner, password: app_owner }
  flyway.enabled: true            # local: migrate at boot with the owner role
durable-tasks.schema.management: migrate
platform:
  environment: local
  web.schema.management: migrate
  security.schema.management: migrate
  security:
    edge: local
    cors.allowed-origins: ["http://localhost:5173"]
management:
  tracing.enabled: false           # the only way to switch tracing off; an empty endpoint is a boot error
  endpoints.web.exposure.include: "*"
logging:
  structured.format.console: ""    # human-readable locally
  level: { {{pkg}}: DEBUG, com.g33ry: DEBUG }
```

**`app/src/main/resources/application-test.yml — loaded by the test base class's `@ActiveProfiles("test")``**

```yaml
platform:
  environment: test
  security.edge: local
  web.schema.management: migrate
  security.schema.management: migrate
durable-tasks.schema.management: migrate
app.paging.cursor-key: dGVzdC1jdXJzb3Ita2V5LXRlc3QtY3Vyc29yLWtleS0xMjM0    # any 32+ bytes, base64; tests only
management:
  tracing.enabled: false
spring.datasource.hikari: { maximum-pool-size: 25, connection-timeout: 15000 }   # one pool shared by every cached test context + engine sweeps
```

The datasource itself comes from Testcontainers (§9); every `${VAR}` in the base file must have a value here or the test context fails on an unresolved placeholder.

## 04. Database

Two roles: `app_owner` owns the schema and runs migrations; `app_rw` is the runtime role and cannot alter DDL. Migrations are Flyway SQL under `db/migration`, numbered `V<yyyyMMddHHmm>__<snake_case>.sql`. Never edit a released file; ship a new version.

The libraries' tables (`tasks`, `task_audit`, `idempotency_keys`, `roles`, `role_permissions`, `user_roles`) are **not** project migrations: each library runs its own Flyway instance with its own history table, before the app's Flyway, controlled by `durable-tasks.schema.management`, `platform.web.schema.management` and `platform.security.schema.management` (`validate` at boot, `migrate` in the migrate job). The project never copies library SQL.

### Migrations to create, in this order

| File | Source |
|---|---|
| `V202608280005__service_clients.sql` | below |
| `V202608280006__grants.sql` | below |
| `V202608280007__event_publication.sql` | every `schema-postgresql*.sql` resource of `spring-modulith-events-jdbc` (§7) |
| `V202608280008__event_publication_cold.sql` | §7 |
| `V202608280009__tenancy_principals.sql` | multi-tenant only (§12) |
| `V202608280010__<module>.sql` … | one per domain module, generated from its entities (§6) |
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
-- Do not write ${...} anywhere in a migration, even in comments: Flyway substitutes placeholders before parsing.
DO $$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'app_rw') THEN CREATE ROLE app_rw LOGIN PASSWORD 'app_rw'; END IF; END $$;
GRANT USAGE ON SCHEMA public TO app_rw;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_rw;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO app_rw;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_rw;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO app_rw;
REVOKE ALL ON flyway_schema_history FROM app_rw; GRANT SELECT ON flyway_schema_history TO app_rw;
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
  ('member', '{{prefix}}:account:read')
ON CONFLICT DO NOTHING;
DELETE FROM role_permissions WHERE role_name IN ('admin','member','service')
  AND (role_name, authority) NOT IN (('admin','{{prefix}}:account:read'),('admin','{{prefix}}:account:create'),('member','{{prefix}}:account:read'));
```

### Table conventions for module migrations

- Primary keys `id uuid PRIMARY KEY` (UUIDv7 generated in Kotlin via `java.util.UUID` from the injected clock — use a small `Ids.newId(clock)` helper in `platform/`).
- `created_at timestamptz NOT NULL`, `updated_at timestamptz NOT NULL`, `version bigint NOT NULL DEFAULT 0` for optimistic locking (ETag = version, §6).
- jOOQ generates `OffsetDateTime?` for `timestamptz` and every `TableField` type parameter is nullable regardless of `NOT NULL`. The domain uses `Instant`; convert only at the repository boundary with two private extensions, `Instant.toDb() = atOffset(ZoneOffset.UTC)` and `OffsetDateTime.toInstant()`, and `filterNotNull()` results of `fetch(field)`. Do not configure a jOOQ `forcedType` converter: it would have to compile before codegen, which is circular in a single module.
- Monetary values as `numeric(19,4)` + `currency char(3)`, mapped to `platform-core`'s `Money`.
- Keyset-paginated lists need an index on `(created_at, id)`.
- Soft delete only when the domain requires it; then `deleted_at timestamptz` and a partial index `WHERE deleted_at IS NULL`.

### Migrate as a job

In non-local environments the container's entrypoint is the same jar. Run migrations before rollout with `java -jar app.jar --spring.main.web-application-type=none --spring.datasource.username=app_owner --spring.datasource.password=$OWNER_PW --durable-tasks.enabled=false --durable-tasks.schema.management=migrate --platform.web.schema.management=migrate --platform.security.schema.management=migrate --app.migrate-only=true`; the app itself boots with `app_rw`, every schema owner validating only, so a deploy that skipped the job stops at boot with the property named. `{{App}}Application` honours `app.migrate-only` by exiting after context start (§5).

## 05. Platform wiring

The libraries auto-configure everything except these project-owned pieces. Create every file in this section.

**`{{App}}Application.kt`**

```yaml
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

**`platform/security/PermissionsConfiguration.kt`**

```kotlin
package {{pkg}}.platform.security

import com.g33ry.platform.security.authz.PermissionSet
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
// one import per module permission enum
import {{pkg}}.account.AccountPermission

@Configuration
class PermissionsConfiguration {
    // PermissionRegistry validates at boot that every @HasAuthority value and every
    // role_permissions.authority row is declared in exactly one of these sets.
    @Bean fun accountPermissions() = PermissionSet(AccountPermission.entries)
}
```

**`platform/security/JdbcPrincipalDirectory.kt`**

```kotlin
package {{pkg}}.platform.security

import com.g33ry.platform.core.security.AppPrincipal
import com.g33ry.platform.core.security.PrincipalKind
import com.g33ry.platform.security.edge.PrincipalDirectory
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import {{pkg}}.generated.jooq.tables.references.ROLE_PERMISSIONS
import {{pkg}}.generated.jooq.tables.references.SERVICE_CLIENTS
import {{pkg}}.generated.jooq.tables.references.SERVICE_CLIENT_ROLES
import {{pkg}}.generated.jooq.tables.references.USER_ROLES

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

**`platform/security/DevTokenChain.kt — local profile only; the library's API chain is default-deny, so the token endpoint needs its own chain`**

```kotlin
package {{pkg}}.platform.security

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.web.SecurityFilterChain

@Configuration
@Profile("local")
class DevTokenChain {
    @Bean @Order(Ordered.HIGHEST_PRECEDENCE)   // same order as the API chain is fine: the matchers are disjoint
    fun devTokenChain(http: HttpSecurity): SecurityFilterChain =
        http.securityMatcher("/dev/token/**")
            .authorizeHttpRequests { it.anyRequest().permitAll() }
            .csrf { it.disable() }.build()
}
```

**`platform/security/DevTokenController.kt — local profile only`**

```kotlin
package {{pkg}}.platform.security

import com.g33ry.platform.security.edge.LocalTokenMinter
import org.springframework.context.annotation.Profile
import org.springframework.web.bind.annotation.*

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
import {{pkg}}.generated.jooq.tables.references.USER_ROLES

@Component
@Profile("local")
class LocalUsersRunner(private val dsl: DSLContext) : ApplicationRunner {
    override fun run(args: org.springframework.boot.ApplicationArguments) {
        dsl.insertInto(USER_ROLES).set(USER_ROLES.SUBJECT, "admin@local").set(USER_ROLES.ROLE_NAME, "admin").onConflictDoNothing().execute()
    }
}
```

The three local-only classes stay in `platform.security`; the §9 coverage test excludes `/dev/**`.

**`platform/web/IdempotencyPurgeJob.kt`**

```kotlin
package {{pkg}}.platform.web

import com.g33ry.durabletasks.Job
import com.g33ry.durabletasks.JobResult
import com.g33ry.durabletasks.ProcessingPolicy
import com.g33ry.durabletasks.Task
import org.jooq.DSLContext
import java.time.Clock
import java.time.Duration
import java.time.Instant
import {{pkg}}.generated.jooq.tables.references.IDEMPOTENCY_KEYS

/** platform-web stores idempotency responses but never deletes them; this job does. */
class IdempotencyPurgeJob(private val dsl: DSLContext, private val clock: Clock, private val ttl: Duration) : Job {
    override val uniqueName = "platform.idempotency-purge"
    override fun nextRunAt(): Instant = clock.instant().plus(Duration.ofHours(1))
    override fun processingPolicy() = ProcessingPolicy(lease = Duration.ofMinutes(2), bucket = "maintenance")
    override fun run(task: Task): JobResult {
        dsl.deleteFrom(IDEMPOTENCY_KEYS).where(IDEMPOTENCY_KEYS.CREATED_AT.lt(clock.instant().minus(ttl))).execute()
        return JobResult.SUCCESS
    }
}
```

**`platform/tasks/TasksConfiguration.kt — the only place handlers and jobs are instantiated`**

```kotlin
package {{pkg}}.platform.tasks

import com.g33ry.platform.web.PlatformWebProperties
import org.jooq.DSLContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock
import {{pkg}}.platform.web.IdempotencyPurgeJob

@Configuration
class TasksConfiguration {
    @Bean fun idempotencyPurgeJob(dsl: DSLContext, clock: Clock, web: PlatformWebProperties) =
        IdempotencyPurgeJob(dsl, clock, web.idempotency.ttl)
    // module handlers/jobs are registered in each module's own <Module>TasksConfiguration (§8)
}
```

## 06. Domain module

Generate this shape for every entry in `{{modules}}`. The example module is `account` with entity `Account(id, email, displayName, status)`; substitute the real entities and operations.

**`account/package-info.kt — Kotlin needs the `@file:` target; Java-style package annotations do not compile`**

```kotlin
@file:org.springframework.modulith.ApplicationModule(displayName = "Account", allowedDependencies = ["platform"])
@file:org.springframework.modulith.PackageInfo

package {{pkg}}.account
```

A module that consumes another module's `api` lists it: `allowedDependencies = ["platform", "account :: api"]`. Never list `internal`.

**`account/AccountPermission.kt`**

```kotlin
package {{pkg}}.account

import com.g33ry.platform.core.security.Permission

enum class AccountPermission(override val authority: String) : Permission {
    READ("{{prefix}}:account:read"),
    CREATE("{{prefix}}:account:create"),
    UPDATE("{{prefix}}:account:update"),
}
```

**`account/api/AccountError.kt — in `api/` so a caller scoped to `account :: api` can catch or rethrow it`**

```kotlin
package {{pkg}}.account.api

import com.g33ry.platform.core.error.ErrorType
import com.g33ry.platform.core.error.PlatformException
import java.util.UUID

enum class AccountError(override val code: String, override val status: Int) : ErrorType {
    NOT_FOUND("account.not_found", 404),
    EMAIL_TAKEN("account.email_taken", 409),
    SUSPENDED("account.suspended", 422),
}

class AccountNotFound(id: UUID) : PlatformException(AccountError.NOT_FOUND, properties = mapOf("accountId" to id))
class EmailTaken(email: String) : PlatformException(AccountError.EMAIL_TAKEN, properties = mapOf("email" to email))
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

import com.g33ry.platform.core.event.DomainEvent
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

import com.g33ry.platform.core.security.AppPrincipal
import com.g33ry.platform.security.authz.HasAuthority
import com.g33ry.platform.web.etag.ETagSupport
import com.g33ry.platform.web.idempotency.RequiresIdempotencyKey
import jakarta.servlet.http.HttpServletRequest
import jakarta.validation.Valid
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import java.util.UUID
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
        ETagSupport.requireIfMatch(request, accounts.get(id).version)   // 409 on stale If-Match
        return accounts.rename(id, body.displayName).toResponse()
    }

    @GetMapping
    @HasAuthority("{{prefix}}:account:read")
    fun list(@RequestParam(required = false) cursor: String?, @RequestParam(defaultValue = "50") size: Int): PageResponse<AccountResponse> =
        accounts.list(cursor, size.coerceIn(1, 200)).let { PageResponse(it.items.map { a -> a.toResponse() }, it.nextCursor) }
}

data class CreateAccountRequest(@field:Email val email: String, @field:Size(min = 1, max = 120) val displayName: String)
data class UpdateAccountRequest(@field:Size(min = 1, max = 120) val displayName: String)
data class AccountResponse(val id: UUID, val email: String, val displayName: String, val status: String)
data class PageResponse<T>(val items: List<T>, val nextCursor: String?)
```

- Request DTOs: `@field:`-targeted Bean Validation, no defaults for required fields.
- Responses are DTOs, never jOOQ records or domain objects. `toResponse()` is a private extension in the same file.
- Path `/api/v1/<plural>`; breaking changes go to `/api/v2`, never a modified v1.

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
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) : AccountApi {

    @Transactional
    fun create(email: String, displayName: String, createdBy: String): Account {
        if (repository.existsByEmail(email)) throw EmailTaken(email)
        val account = repository.insert(Account.new(Ids.newId(clock), email, displayName, clock.instant()))
        repository.grantRole(subject = email, role = "member")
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

import com.g33ry.platform.core.paging.Cursor
import com.g33ry.platform.core.paging.CursorCodec
import org.jooq.DSLContext
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID
import {{pkg}}.generated.jooq.tables.references.ACCOUNTS
import {{pkg}}.generated.jooq.tables.references.USER_ROLES

@Repository
class AccountRepository(private val dsl: DSLContext, private val cursors: CursorCodec) {

    fun findById(id: UUID): Account? = dsl.selectFrom(ACCOUNTS).where(ACCOUNTS.ID.eq(id)).fetchOne()?.toDomain()
    fun existsByEmail(email: String): Boolean = dsl.fetchExists(ACCOUNTS, ACCOUNTS.EMAIL.eq(email))

    fun insert(a: Account): Account = dsl.insertInto(ACCOUNTS)
        .set(ACCOUNTS.ID, a.id).set(ACCOUNTS.EMAIL, a.email).set(ACCOUNTS.DISPLAY_NAME, a.displayName)
        .set(ACCOUNTS.STATUS, a.status.name).set(ACCOUNTS.CREATED_AT, a.createdAt).set(ACCOUNTS.UPDATED_AT, a.createdAt)
        .returning().fetchSingle().toDomain()

    fun update(a: Account, now: Instant): Account = dsl.update(ACCOUNTS)
        .set(ACCOUNTS.DISPLAY_NAME, a.displayName).set(ACCOUNTS.STATUS, a.status.name)
        .set(ACCOUNTS.UPDATED_AT, now).set(ACCOUNTS.VERSION, ACCOUNTS.VERSION.plus(1))
        .where(ACCOUNTS.ID.eq(a.id)).and(ACCOUNTS.VERSION.eq(a.version))
        .returning().fetchOne()?.toDomain() ?: throw StaleAccount(a.id)   // ErrorType with 409

    fun grantRole(subject: String, role: String) {
        dsl.insertInto(USER_ROLES).set(USER_ROLES.SUBJECT, subject).set(USER_ROLES.ROLE_NAME, role).onConflictDoNothing().execute()
    }

    fun list(cursor: String?, size: Int): Page<Account> {
        val after = cursor?.let { cursors.decode(Cursor(it)) }
        var q = dsl.selectFrom(ACCOUNTS).where()
        if (after != null) q = q.and(ACCOUNTS.CREATED_AT.gt(Instant.parse(after.getValue("t"))).or(
            ACCOUNTS.CREATED_AT.eq(Instant.parse(after.getValue("t"))).and(ACCOUNTS.ID.gt(UUID.fromString(after.getValue("id"))))))
        val rows = q.orderBy(ACCOUNTS.CREATED_AT, ACCOUNTS.ID).limit(size + 1).fetch().map { it.toDomain() }
        val page = rows.take(size)
        val next = rows.getOrNull(size)?.let { _ -> page.last() }?.let { cursors.encode(mapOf("t" to it.createdAt.toString(), "id" to it.id.toString())).token }
        return Page(page, next)
    }
}

data class Page<T>(val items: List<T>, val nextCursor: String?)
```

`CursorCodec` is not auto-configured: declare one bean in `platform/web/PagingConfiguration.kt` from a secret property `app.paging.cursor-key` (32 random bytes, base64, from the environment) — `CursorCodec(currentKey = decoded, previousKeys = listOfNotNull(previous))`. A tampered cursor is rendered by the library as 400 `paging.invalid_cursor`.

Listeners in other modules react to events with `@ApplicationModuleListener` (async, after commit, persisted by the Modulith JDBC registry, republished on restart). A listener that does real work enqueues a durable task rather than doing the work inline (§8).

## 07. Events

Modules communicate two ways. **Synchronous calls** through the other module's `api/` interface when the caller needs an answer or must fail if the other module fails. **Domain events** when a module announces a fact and must not care who reacts. Both are enforced by Modulith; nothing else crosses a module boundary.

### Synchronous calls

- Use for queries (`AccountApi.find(id)`) and for commands that are part of the caller's own operation and must roll back with it (`BillingApi.reserveCredit(...)` inside an order creation).
- The interface and its DTOs live in `<module>/api/`; the implementation is the module's own `@Service` (§6: `AccountService : AccountApi`). The caller injects the interface and declares `"account :: api"` in `package-info.kt`.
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

Persisted by Spring Modulith's JDBC event publication registry: a publication is written in the publishing transaction, delivered asynchronously after commit, marked complete when the listener returns, archived, and re-delivered after a crash. No message broker is part of the base.

### Schema

Add one migration, `V202608280007__event_publication.sql`, containing every `schema-postgresql*.sql` resource from the `spring-modulith-events-jdbc` jar of the pinned version, concatenated (publication table plus the archive table used by `completion-mode: archive`). Do not enable `spring.modulith.events.jdbc.schema-initialization`; Flyway owns DDL.

### Contract

- An event is an immutable `data class` in `<module>/events/` implementing `platform-core`'s `DomainEvent` (`eventId`, `occurredAt`, `version`). Name it in the past tense: `AccountCreated`, `InvoiceIssued`.
- Payload carries ids and the facts that changed, never entities or jOOQ records. Adding a field is a new `version` with a default so archived publications still deserialize; removing or renaming a field is a new event class.
- Published only from a `@Transactional` service method through `ApplicationEventPublisher`, after the state change it describes is written.
- Consumed only with `@ApplicationModuleListener` (= `@Async @Transactional(REQUIRES_NEW) @TransactionalEventListener`). Listeners are idempotent: the same publication may be delivered twice after a crash.
- A listener does at most one of: update its own module's state, or enqueue a durable task (§8). Outbound calls, retries and long work never run inside a listener.
- The publishing module never depends on who listens; a module reacting to another module's event depends on `<module> :: events` in its `package-info.kt`.

**`billing/package-info.kt — depending on another module's events`**

```kotlin
@file:org.springframework.modulith.ApplicationModule(displayName = "Billing", allowedDependencies = ["platform", "account :: api", "account :: events"])
@file:org.springframework.modulith.PackageInfo

package {{pkg}}.billing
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

### Redelivery and cleanup

`republish-outstanding-events-on-restart: true` (§3) re-delivers publications that were incomplete when the process died. Publications that stay incomplete while the process is alive (a listener threw) are resubmitted by a durable-tasks job; failed listeners are therefore visible as repeated log errors, not silently lost.

**`platform/events/ResubmitIncompletePublicationsJob.kt (+ bean in TasksConfiguration)`**

```kotlin
package {{pkg}}.platform.events

import com.g33ry.durabletasks.*
import org.springframework.modulith.events.IncompleteEventPublications
import java.time.Clock
import java.time.Duration
import java.time.Instant

class ResubmitIncompletePublicationsJob(private val publications: IncompleteEventPublications, private val clock: Clock) : Job {
    override val uniqueName = "platform.resubmit-incomplete-publications"
    override fun nextRunAt(): Instant = clock.instant().plus(Duration.ofMinutes(5))
    override fun processingPolicy() = ProcessingPolicy(lease = Duration.ofMinutes(2), bucket = "maintenance")
    override fun run(task: Task): JobResult {
        publications.resubmitIncompletePublicationsOlderThan(Duration.ofMinutes(5))
        return JobResult.SUCCESS
    }
}

// TasksConfiguration:  @Bean fun resubmitPublications(p: IncompleteEventPublications, c: Clock): Job = ResubmitIncompletePublicationsJob(p, c)
```

### Retention: nothing is deleted

Completed publications go to Modulith's `event_publication_archive` (`completion-mode: archive`). They are never deleted; a daily job moves rows older than 30 days into a project-owned cold table that a later exporter (S3 or similar) drains. Migration `V202608280008__event_publication_cold.sql`:

**`V202608280008__event_publication_cold.sql`**

```sql
CREATE TABLE event_publication_cold (
    id               uuid PRIMARY KEY,
    listener_id      text NOT NULL,
    event_type       text NOT NULL,
    serialized_event text NOT NULL,
    publication_date timestamptz NOT NULL,
    completion_date  timestamptz NOT NULL,
    moved_at         timestamptz NOT NULL,
    exported_at      timestamptz            -- set by the future exporter; NULL = still to ship
);
CREATE INDEX event_publication_cold_unexported ON event_publication_cold (moved_at) WHERE exported_at IS NULL;
```

**`platform/events/ColdStoreArchivedPublicationsJob.kt (+ bean in TasksConfiguration)`**

```kotlin
class ColdStoreArchivedPublicationsJob(private val dsl: DSLContext, private val clock: Clock) : Job {
    override val uniqueName = "platform.cold-store-archived-publications"
    override fun nextRunAt(): Instant = LocalDate.now(clock).plusDays(1).atTime(3, 0).toInstant(ZoneOffset.UTC)
    override fun processingPolicy() = ProcessingPolicy(lease = Duration.ofMinutes(10), bucket = "maintenance")
    override fun run(task: Task): JobResult {
        val cutoff = clock.instant().minus(Duration.ofDays(30))
        dsl.transaction { tx ->
            val ctx = tx.dsl()
            ctx.insertInto(EVENT_PUBLICATION_COLD, EVENT_PUBLICATION_COLD.ID, EVENT_PUBLICATION_COLD.LISTENER_ID, EVENT_PUBLICATION_COLD.EVENT_TYPE,
                    EVENT_PUBLICATION_COLD.SERIALIZED_EVENT, EVENT_PUBLICATION_COLD.PUBLICATION_DATE, EVENT_PUBLICATION_COLD.COMPLETION_DATE, EVENT_PUBLICATION_COLD.MOVED_AT)
                .select(ctx.select(EVENT_PUBLICATION_ARCHIVE.ID, EVENT_PUBLICATION_ARCHIVE.LISTENER_ID, EVENT_PUBLICATION_ARCHIVE.EVENT_TYPE,
                    EVENT_PUBLICATION_ARCHIVE.SERIALIZED_EVENT, EVENT_PUBLICATION_ARCHIVE.PUBLICATION_DATE, EVENT_PUBLICATION_ARCHIVE.COMPLETION_DATE, DSL.inline(clock.instant()))
                    .from(EVENT_PUBLICATION_ARCHIVE).where(EVENT_PUBLICATION_ARCHIVE.COMPLETION_DATE.lt(cutoff)))
                .onConflictDoNothing().execute()
            ctx.deleteFrom(EVENT_PUBLICATION_ARCHIVE).where(EVENT_PUBLICATION_ARCHIVE.COMPLETION_DATE.lt(cutoff)).execute()
        }
        return JobResult.SUCCESS
    }
}
```

Insert and delete run in one transaction, so a row is in exactly one of the two tables at all times. The exporter, when built, is another job: read `exported_at IS NULL` in batches, write to object storage, set `exported_at`; only then may a separate retention decision delete cold rows. Check the archive table's column names against the copied Modulith DDL before generating the jOOQ references.

### Testing

**`test/.../billing/BillingEventsTest.kt`**

```kotlin
@ApplicationModuleTest(extraIncludes = ["account"])
class BillingEventsTest : IntegrationTest() {
    @Test
    fun `account creation provisions a customer`(scenario: org.springframework.modulith.test.Scenario) {
        val id = UUID.randomUUID()
        scenario.publish(AccountCreated(UUID.randomUUID(), clock.instant(), accountId = id, email = "e@x.io"))
            .andWaitForStateChange { customers.findByAccount(id) }
            .andVerify { it.shouldNotBeNull() }
    }
}
```

Module tests use `@ApplicationModuleTest` so only the module under test and its declared dependencies boot; a publishing module's test asserts the event with `scenario.stimulate { service.create(...) }.andWaitForEventOfType(AccountCreated::class.java).toArriveAndVerify { ... }`. The `ModularityTest` (§9) fails when a listener reaches into another module's `internal`.

### Externalizing later

If a broker is introduced, annotate the event with `@Externalized("<topic>::#{#this.accountId}")` and add the matching `spring-modulith-events-<kafka|amqp|sqs>` starter; nothing else in the module changes. Not part of the base.

## 08. Tasks and jobs

All deferred and recurring work goes through durable-tasks. A **handler is a class** holding its dependencies and its `process` method; the module's `@Configuration` creates it with `new` and wraps it in the library's `TaskHandler`. Task type strings are `<module>.<verb-noun>`, declared as a `const` next to the handler.

**`account/internal/SendWelcomeEmailHandler.kt`**

```kotlin
package {{pkg}}.account.internal

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.g33ry.durabletasks.ProcessResult
import com.g33ry.durabletasks.Task
import {{pkg}}.platform.mail.Mailer

class SendWelcomeEmailHandler(private val mailer: Mailer, private val json: ObjectMapper) {
    data class Payload(val email: String)

    fun process(task: Task): ProcessResult {
        val payload: Payload = json.readValue(task.data)
        mailer.send(to = payload.email, template = "welcome")   // must be idempotent: the task may run twice
        return ProcessResult.Done
    }

    companion object { const val TYPE = "account.send-welcome-email" }
}
```

**`account/internal/AccountTasksConfiguration.kt`**

```kotlin
package {{pkg}}.account.internal

import com.fasterxml.jackson.databind.ObjectMapper
import com.g33ry.durabletasks.ExponentialRetryPolicy
import com.g33ry.durabletasks.ProcessingPolicy
import com.g33ry.durabletasks.SimpleConcurrencyPolicy
import com.g33ry.durabletasks.TaskHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Duration
import {{pkg}}.platform.mail.Mailer

@Configuration
class AccountTasksConfiguration {
    @Bean
    fun sendWelcomeEmail(mailer: Mailer, json: ObjectMapper): TaskHandler {
        val handler = SendWelcomeEmailHandler(mailer, json)
        return TaskHandler(
            matches = { it == SendWelcomeEmailHandler.TYPE },
            processor = handler::process,
            concurrency = SimpleConcurrencyPolicy(permits = 4),
            processing = ProcessingPolicy(lease = Duration.ofSeconds(30), bucket = "email"),
            retry = ExponentialRetryPolicy(delay = Duration.ofSeconds(10), multiplier = 4.0, maxCount = 6, maxDelay = Duration.ofMinutes(30)),
        )
    }
}
```

**`account/internal/AccountCreatedListener.kt — event → task`**

```kotlin
package {{pkg}}.account.internal

import com.g33ry.durabletasks.NewTask
import com.g33ry.durabletasks.TaskService
import com.g33ry.platform.core.id.deterministicId
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.stereotype.Component
import {{pkg}}.account.events.AccountCreated

@Component
class AccountCreatedListener(private val tasks: TaskService) {
    @ApplicationModuleListener
    fun on(event: AccountCreated) {
        tasks.enqueue(NewTask(
            id = deterministicId(SendWelcomeEmailHandler.TYPE, event.accountId.toString()),   // duplicate events -> one task
            type = SendWelcomeEmailHandler.TYPE,
            data = SendWelcomeEmailHandler.Payload(event.email),
        ))
    }
}
```

Enqueue directly from a `@Transactional` service method when the task must exist iff the business write commits (same transaction); use the listener form when another module owns the reaction.

**`billing/internal/NightlyInvoiceJob.kt — recurring job, same class-plus-config rule`**

```kotlin
package {{pkg}}.billing.internal

import com.g33ry.durabletasks.*
import java.time.*

class NightlyInvoiceJob(private val invoices: InvoiceService, private val clock: Clock) : Job {
    override val uniqueName = "billing.nightly-invoice"          // stable forever; renaming = migration
    override fun nextRunAt(): Instant = LocalDate.now(clock).plusDays(1).atTime(2, 0).toInstant(ZoneOffset.UTC)
    override fun processingPolicy() = ProcessingPolicy(lease = Duration.ofMinutes(5), bucket = "bulk")
    override fun run(task: Task): JobResult { invoices.issueFor(LocalDate.now(clock)); return JobResult.SUCCESS }
}

// in BillingTasksConfiguration:  @Bean fun nightlyInvoice(s: InvoiceService, c: Clock): Job = NightlyInvoiceJob(s, c)
```

| Choice | Value to use |
|---|---|
| bucket | `default` for normal work, `email` / `webhook` for outbound calls, `bulk` for long jobs, `maintenance` for platform jobs — one slow bucket never starves another |
| lease | 2× the handler's p99 duration; minimum 30 s |
| permits | outbound-call handlers: ≤ the downstream rate you may use; CPU-bound: number of cores |
| retry | `ExponentialRetryPolicy`; after `maxCount` the task is `DEAD` and visible on `/actuator/durabletasks/dead` |
| priority | `Priority.NORMAL` unless a human is waiting on it (`HIGH`) |
| payload | a small `data class` nested in the handler; ids not entities; bump `dataVersion` when its shape changes and accept both in `process` |

## 09. Tests

**`test/.../IntegrationTest.kt — base for every Spring test`**

```kotlin
package {{pkg}}

import com.g33ry.platform.observability.test.MutableClock
import com.g33ry.platform.security.edge.LocalTokenMinter
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.assertj.MockMvcTester
import org.testcontainers.containers.PostgreSQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.springframework.beans.factory.annotation.Autowired
import java.time.Clock

@SpringBootTest(properties = ["spring.flyway.enabled=true", "durable-tasks.due-work-interval=100ms"])
@ActiveProfiles("test")
@Testcontainers
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
@Import(IntegrationTest.TestClock::class)   // a nested @TestConfiguration in an ABSTRACT base is never auto-detected
abstract class IntegrationTest {
    @Autowired lateinit var mvc: MockMvcTester
    @Autowired lateinit var clock: MutableClock
    @Autowired lateinit var minter: LocalTokenMinter
    @Autowired lateinit var engine: com.g33ry.durabletasks.TaskEngine

    fun bearer(email: String) = "Bearer ${minter.mintForHuman(email)}"

    /** Drive the task engine deterministically: advance the app's own clock, then force a sweep. */
    fun advanceClockAndSweep(by: java.time.Duration) { clock.advance(by); engine.sweepNowAndAwait() }

    @TestConfiguration
    class TestClock { @Bean @Primary fun clock(): Clock = MutableClock() }

    companion object {
        @Container @ServiceConnection @JvmStatic
        val postgres = PostgreSQLContainer("postgres:17-alpine").withUsername("app_owner").withPassword("app_owner")
    }
}
```

Use unique subjects per test (`"admin-${UUID.randomUUID()}@test"`); reusing fixed subjects across tests makes tenant resolution flaky. Test users are inserted by each test through the repository (`grantRole`) — never through `spring-security-test`'s `jwt()`, which bypasses the library's converter and `PrincipalDirectory`.

**`test/.../ArchitectureTest.kt`**

```kotlin
package {{pkg}}

import com.g33ry.platform.security.test.PlatformSecurityArchRules
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.junit.AnalyzeClasses
import com.tngtech.archunit.junit.ArchTest
import com.tngtech.archunit.lang.ArchRule
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.*

@AnalyzeClasses(packagesOf = [{{App}}Application::class], importOptions = [ImportOption.DoNotIncludeTests::class])
class ArchitectureTest {
    @ArchTest val jwtStaysAtTheEdge: ArchRule = PlatformSecurityArchRules.jwtStaysAtTheEdge
    @ArchTest val noRawPreAuthorize: ArchRule = PlatformSecurityArchRules.noRawPreAuthorize

    @ArchTest val noSystemClock: ArchRule = noClasses().should().callMethod(java.time.Instant::class.java, "now")
        .orShould().callMethod(java.time.LocalDate::class.java, "now").orShould().callMethod(java.time.LocalDateTime::class.java, "now")
        .orShould().callMethod(java.time.OffsetDateTime::class.java, "now").orShould().callMethod(java.time.ZonedDateTime::class.java, "now")
        .orShould().callMethod(System::class.java, "currentTimeMillis").orShould().callMethod(java.time.Clock::class.java, "systemUTC")
        .orShould().callMethod(java.time.Clock::class.java, "systemDefaultZone")
        .because("time comes from the injected Clock")

    @ArchTest val sqlOnlyInRepositories: ArchRule = noClasses().that().resideOutsideOfPackages("..internal..", "..platform..", "..generated..")
        .should().dependOnClassesThat().resideInAPackage("org.jooq..")

    @ArchTest val noSpringScheduling: ArchRule = noClasses().should().dependOnClassesThat()
        .resideInAnyPackage("org.springframework.scheduling..").because("durable-tasks owns background work")

    @ArchTest val controllersInWeb: ArchRule = classes().that().areAnnotatedWith(org.springframework.web.bind.annotation.RestController::class.java)
        .and().areNotAnnotatedWith(org.springframework.context.annotation.Profile::class.java)   // DevTokenController
        .should().resideInAPackage("..web..")
}
```

**`test/.../ModularityTest.kt · GateAlignmentTest.kt · SecurityCoverageTest.kt`**

```kotlin
class ModularityTest {
    private val modules = org.springframework.modulith.core.ApplicationModules.of({{App}}Application::class.java)
    @Test fun `modules respect boundaries`() = modules.verify()
    @Test fun `document`() = org.springframework.modulith.docs.Documenter(modules).writeDocumentation()
}

/** The detekt ForbiddenMethodCall list and the ArchUnit noSystemClock rule must name the same methods. */
class GateAlignmentTest {
    @Test fun `detekt and archunit forbid the same clock calls`() {
        val yaml = File("config/detekt/detekt.yml").readText()
        listOf("java.time.Instant.now()", "java.time.LocalDate.now()", "java.time.LocalDateTime.now()", "java.time.OffsetDateTime.now()",
               "java.time.ZonedDateTime.now()", "java.lang.System.currentTimeMillis()", "java.time.Clock.systemUTC()", "java.time.Clock.systemDefaultZone()")
            .forEach { yaml shouldContain it }
    }
}

/** Every request-mapped handler outside /dev/** and actuator carries @HasAuthority. */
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
}
```

The library emits `auth.unauthorized` (401) and `auth.forbidden` (403). Handler tests call `handler.process(task)` directly with a hand-built `Task`; engine behaviour is the library's to test, not the project's. Time-dependent logic is tested with `clock.fixedAt(...)` / `clock.advance(...)`, and anything that needs the engine to run uses the base class's `advanceClockAndSweep` — not `durable-tasks-test`'s helper of the same name, which takes the library's own, different `MutableClock` class.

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
        image: postgres:17-alpine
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
    image: postgres:17-alpine
    environment: { POSTGRES_DB: {{name}}, POSTGRES_USER: app_owner, POSTGRES_PASSWORD: app_owner }
    ports: ["5432:5432"]
    volumes: [dbdata:/var/lib/postgresql/data]
  codegen:
    image: postgres:17-alpine
    environment: { POSTGRES_DB: codegen, POSTGRES_USER: codegen, POSTGRES_PASSWORD: codegen }
    ports: ["5433:5432"]
    tmpfs: [/var/lib/postgresql/data]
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
  tasks:   { cmds: ["curl -s localhost:8081/actuator/durabletasks/overview | jq"] }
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

1. `platform/tenancy/Tenancy.kt`: import `com.g33ry.durabletasks.TenantId` (do not declare your own — `NewTask.tenantId` and `Task.tenantId` are typed with the library's) and add `val AppPrincipal.tenantId: TenantId get() = TenantId(UUID.fromString(requireAttribute("tenant")))`, plus a `CurrentTenant` holder (`ScopedValue` or `ThreadLocal`) with `runWithTenant(id) { }` for code that runs outside a request.
2. Migration `V202608280009__tenancy_principals.sql`: `ALTER TABLE user_roles ADD COLUMN tenant_id uuid NOT NULL; CREATE UNIQUE INDEX user_roles_one_tenant ON user_roles (subject, tenant_id);` (the library's copied `V1__roles.sql` is immutable, so alter, never edit) and `tenant_id` on `service_clients` (§4). One subject belongs to one tenant: enforce it with a unique index on `(subject)` if that is the product rule, otherwise `ORDER BY` in the directory query so resolution is deterministic. `JdbcPrincipalDirectory` then sets `attributes = mapOf("tenant" to tenantId.toString())`.
3. Every tenant-scoped table has `tenant_id uuid NOT NULL`, `ENABLE ROW LEVEL SECURITY`, and `CREATE POLICY tenant_isolation ON <t> USING (tenant_id = current_setting('app.tenant_id')::uuid)`. `app_rw` must not be the table owner (owners bypass RLS) — the grants migration already guarantees that.
4. `platform/tenancy/TenantConnectionInterceptor.kt`: a jOOQ `ExecuteListener` bean that, at `executeStart`, runs `SELECT set_config('app.tenant_id', ?, true)` as a bound `PreparedStatement` on the same connection (`SET LOCAL` cannot take a bind parameter, and a plain `Statement` mixes wire protocols with jOOQ's prepared statements and closes them). The tenant comes from `CurrentTenant`, which a request filter fills from the `AppPrincipal`; a tenant-scoped statement with no tenant set throws. **Hard rule, not hygiene: `set_config(..., true)` is transaction-local, so every tenant-scoped database access must run inside an explicit transaction** (`@Transactional(readOnly = true)` on reads included) — outside one, `set_config` and the query are two separate implicit transactions and Postgres discards the setting before the query runs, so the access fails loudly (`unrecognized configuration parameter`, or `invalid input syntax for type uuid: ""` if a prior transaction on the same pooled connection had set and released it — both are the correct failure, do not assert on one specific message). **Never respond to that failure by changing the third argument to `false` (session scope)** — session scope persists across statements, which on a pooled connection leaks one request's tenant into whichever unrelated request borrows that connection next; that is strictly worse than the loud failure it would appear to fix.
5. Anything that runs outside a request carries the tenant explicitly: task payloads via `NewTask.tenantId` (the handler wraps `process` in `runWithTenant`), and every cross-module `DomainEvent` payload carries `tenantId: UUID` because a listener has no request context.
6. Cross-tenant system jobs (nightly summaries, expiry sweeps) never query across tenants: a `TenantsRepository.allTenantIds()` reads `SELECT DISTINCT tenant_id FROM user_roles` (not RLS-protected) and the job loops `runWithTenant(id) { }` per tenant. `app_rw` stays a plain role without `BYPASSRLS`.
7. ArchUnit rule: no `@Repository` outside the modules listed in a `TENANT_SCOPED_MODULES` constant may depend on a tenant-scoped table's generated jOOQ class (ArchUnit cannot see SQL, so the rule is structural); plus a `TenancyTest` that, per tenant-scoped table, proves two tenants see disjoint rows, that a tenant-scoped read issued outside an explicit transaction fails (item 4's hard rule), and that a query with no tenant set throws rather than silently returning nothing (only reachable with the strict `current_setting` in item 3 — never the `missing_ok` form).

## 13. Library reference

Facts verified against spring-platform `v0.3.0` and durable-tasks `v0.2.0`; both publish sources jars. Anything not listed here is not part of the contract.

| Artifact | Provides (auto-configured) | Project must supply |
|---|---|---|
| `platform-core` | `ErrorType{code, status, message}`, `PlatformException(errorType, message = errorType.message, properties, cause)`, `Permission`, `PrincipalKind`, `AppPrincipal`, `Money`, `Cursor`/`CursorCodec`, `DomainEvent`, `deterministicId(namespace, id)`, `Identifier` | — |
| `platform-web` | `Problems`, `FrameworkExceptionHandler`, Jackson defaults, `AppPrincipal` argument resolver, `Idempotency-Key` filter + `JdbcIdempotencyStore`, `ETagSupport`; props `platform.web.idempotency.enabled\|ttl` | `platform.web.schema.management`; purge job |
| `platform-security` | `@HasAuthority`, `PermissionSet`, `PermissionRegistry`, JDBC role reader, API chain (default-deny) + management chain, edges `cloudflare\|oidc\|local`, `LocalTokenMinter` bean (local edge), RFC 9457 401/403; props `platform.security.edge\|access.*\|cors.*\|local.*\|management.permitted-endpoints` | `PrincipalDirectory` bean, ≥1 `PermissionSet`, `platform.security.edge`, `platform.security.schema.management` |
| `platform-observability` | `Clock` bean (`platform.clock=system`), common tags (`platform.environment`), HTTP SLO buckets, `ObservedAspect`, MDC filter with `RequestContextContributor`s; testFixtures `MutableClock` | OTLP endpoint config |
| `durable-tasks-spring-boot-starter` | engine wired to the `DataSource`, discovers `TaskHandler` and `Job` beans, Actuator endpoint `durabletasks` (overview, dead, scheduled, resume, cancel), Micrometer gauges, `TaskAlertSink` (override by bean); props `durable-tasks.*` | `durable-tasks.schema.management`, `flyway-core` + `flyway-database-postgresql` on the classpath |
| `durable-tasks-test` | `DurableTasksPostgresTest`, `advanceClockAndSweep(clock, engine, by)` | — |

| Type | Signature |
|---|---|
| `TaskHandler` | `TaskHandler(matches: (String)->Boolean, processor: (Task)->ProcessResult, concurrency = SimpleConcurrencyPolicy(10), processing = ProcessingPolicy(lease=60s, bucket="default"), retry = ExponentialRetryPolicy())` |
| `ProcessResult` | `Done` \| `RescheduleAt(at: Instant)` |
| `NewTask` | `NewTask(id: UUID, type: String, data: Any? = null, priority = Priority.NORMAL, runAt: Instant? = null, tenantId: TenantId? = null, subtype: String? = null, kind = TaskKind.TASK, dataVersion = 1)` |
| `Job` | `uniqueName`, `nextRunAt(): Instant`, `run(task): JobResult(SUCCESS\|END)`; optional `processingPolicy()`, `failureRetryPolicy()`, `concurrencyPolicy()`, `initialData()` |
| `ExponentialRetryPolicy` | `(delay = 10s, multiplier = 4.0, maxCount = 5, maxDelay = 10min)`; exhausted → `DEAD` |
| `Priority` | `URGENT(0) HIGH(2) NORMAL(5) LOW(8)`, `Priority.of(0..9)` |
| `PrincipalDirectory` | `findHumanByEmail(email): AppPrincipal?`, `findServiceClient(clientId): AppPrincipal?`; `null` → 403 |
| `LocalTokenMinter` | `mintForHuman(email, ttl = 1h)`, `mintForService(clientId, ttl = 1h)`; issuer/audience from `platform.security.local.issuer\|audience` |
| `MutableClock` | `fixedAt(instant)`, `advance(duration)`, `reset()` — two unrelated classes exist with this name: `com.g33ry.platform.observability.test.MutableClock` (use this one as the app's Clock bean) and `com.g33ry.durabletasks.test.MutableClock` (only for `durable-tasks-test`'s own helpers) |
| `TenantId` | `com.g33ry.durabletasks.TenantId(value: UUID)` value class, used by `NewTask`/`Task` |

## 14. Verification

Run in order after generation; every step must pass before the project is considered created.

1. `docker compose up -d --wait` — both databases healthy.
2. `./gradlew :app:jooqCodegen` — migrations apply to the codegen DB via `psql` and `build/generated-src/jooq` contains every table from §4 and §6.
3. `./gradlew spotlessCheck detektMain detektTest` — zero issues.
4. `./gradlew check koverVerify` — Architecture, Modularity, GateAlignment, SecurityCoverage and every module test green; coverage ≥ the configured minimum.
5. `./gradlew :app:bootRun --args='--spring.profiles.active=local'` — boots; log shows `PermissionRegistry` validated N authorities and durable-tasks started with the `platform.idempotency-purge` job scheduled.
6. `curl -s 'localhost:8080/dev/token?email=admin@local'` → token; `POST /api/v1/accounts` without `Idempotency-Key` → 400 problem; with it → 201; replay → identical 201; `GET` unknown id → 404 with `code=account.not_found`; no token → 401 problem.
7. `curl localhost:8081/actuator/durabletasks/overview` → JSON with state counts; `/actuator/health/readiness` → UP; `/actuator/prometheus` contains `durabletasks_dead`.
8. Stop the app with SIGTERM while a task is processing → log shows graceful shutdown within `durable-tasks.shutdown-timeout`, and on restart the task completes (not duplicated).
9. Push a branch → CI green on the first run with no manual steps.
