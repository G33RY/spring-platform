# 01. Repository layout

**Step 1 of 14.** This page sets up the exact directory tree of the new project.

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

## Next steps

- [02. Build files](02-build-files.md): Gradle settings, the version catalog, convention plugins and the app build.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Concepts](../concepts.md): what the four libraries do with each request.
