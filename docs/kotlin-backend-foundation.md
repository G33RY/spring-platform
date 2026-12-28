# Kotlin Backend Foundation

Everything needed to generate a new Kotlin / Spring Boot backend on top of **spring-platform**. Every file on pages 01–14 is created exactly as shown, with the placeholders in [§0](#00-inputs-and-rules) substituted. Nothing here is optional unless it says so.

**Stack:** Kotlin 2.5.0 · Spring Boot 4.2.1 · Jackson 3.1 (Boot-managed) · JDK 25 toolchain · Gradle 9.9.4 · PostgreSQL 18 · jOOQ 3.21 · Flyway 12 (Boot-managed) · Spring Modulith 2.2 · spring-platform 0.10.0

## How to use this guide

Collect the inputs in [§0](#00-inputs-and-rules) first, then work through the 14 pages below in order: each one builds on the files the earlier ones created, and each ends with a link to the next.

To give the whole guide to a generator, give it this page and then `backend-foundation/*.md` in file-name order. That rebuilds the original single document in its original order.

1. [01. Repository layout](backend-foundation/01-repository-layout.md): the exact directory tree to generate.
2. [02. Build files](backend-foundation/02-build-files.md): Gradle settings, the version catalog, convention plugins and the app build.
3. [03. Configuration](backend-foundation/03-configuration.md): `application.yml` and its local and test profiles.
4. [04. Database](backend-foundation/04-database.md): the migrations to create, table conventions and the migrate job.
5. [05. Platform wiring](backend-foundation/05-platform-wiring.md): the beans and classes the libraries ask the project for.
6. [06. Domain module](backend-foundation/06-domain-module.md): one module's declarations, permissions, errors, API, events, controller, service and repository.
7. [07. Events](backend-foundation/07-events.md): synchronous calls, domain events, recovery and retention.
8. [08. Background work](backend-foundation/08-background-work.md): scheduled jobs, retrying work from the database, and alerts.
9. [09. Tests](backend-foundation/09-tests.md): the integration test base, the architecture and coverage tests, and the shape of every endpoint and job test.
10. [10. CI](backend-foundation/10-ci.md): the GitHub Actions workflow, dependency locking and Dependabot.
11. [11. Run locally](backend-foundation/11-run-locally.md): Compose, the task runner, the Dockerfile and the deploy order.
12. [12. Multi-tenant add-on](backend-foundation/12-multi-tenant.md): what `{{tenancy}} = multi` adds.
13. [13. Library reference](backend-foundation/13-library-reference.md): the spring-platform API the generated code relies on.
14. [14. Verification](backend-foundation/14-verification.md): the steps that prove a generated project works.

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
| `{{tenancy}}` | `single` \| `multi` — `multi` adds [§12](backend-foundation/12-multi-tenant.md) | `single` |
| `{{ghOwner}}` | GitHub owner of the generated repo | `G33RY` |

### Rules the generated code must follow

- Types that the libraries provide are **imported, never redeclared**: `ErrorType`, `PlatformException`, `Permission`, `AppPrincipal`, `PrincipalKind`, `PermissionSet`, `HasAuthority`, `RequiresIdempotencyKey`, `Problems`, `ETagSupport`, `Money`, `CurrencyCode`, `CursorCodec`, `DomainEvent`, the `Clock` bean, `MutableClock`.
- No `Instant.now()`, `LocalDate.now()`, `System.currentTimeMillis()`, `Clock.systemUTC()` in `src/main`. Time comes from the injected `java.time.Clock` (provided by `platform-observability`, zone from `platform.clock.zone`). Enforced by detekt and ArchUnit ([§2](backend-foundation/02-build-files.md), [§9](backend-foundation/09-tests.md)).
- No `@PreAuthorize`/`@PostAuthorize` outside the library; every non-public endpoint carries `@HasAuthority("<authority>")` and every authority string is in a module's permission enum. Enforced at boot by `PermissionRegistry` and by ArchUnit.
- Every mutating `POST` that creates something carries `@RequiresIdempotencyKey`.
- Modules talk through `api/` and events only; `internal/` is closed. Enforced by Spring Modulith. Cross-module events go through Modulith's JDBC event publication registry ([§7](backend-foundation/07-events.md)).
- SQL lives only in `*Repository.kt` classes (`internal/` in a module, `platform/` for shared wiring) via jOOQ generated code; no string SQL in services or controllers.
- Background work is a `ScheduledJob` run by the project's `JobRunner` ([§8](backend-foundation/08-background-work.md)): Spring scheduling underneath, at most one run at a time across instances, every run recorded in the `job_run` table, time-limited, idempotent, and alerting on failure. Work that must be retried is a database row with a state, an attempt count and a next-attempt timestamp, which a job picks up ([§8](backend-foundation/08-background-work.md)). Never `@Scheduled`, `@Async`, or a hand-rolled thread outside `platform/jobs`.
- Every job is its own class; the module's `@Configuration` only instantiates it ([§8](backend-foundation/08-background-work.md)).

## Next steps

- [01. Repository layout](backend-foundation/01-repository-layout.md): start generating, with the directory tree.
- [13. Library reference](backend-foundation/13-library-reference.md): the spring-platform API the generated code relies on.
- [Concepts](concepts.md): what the libraries do with each request.
