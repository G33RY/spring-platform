# Contributing

Thanks for taking the time to improve spring-platform. Issues and pull requests are
welcome.

## Before you open a pull request

1. Open an issue first for anything larger than a small fix, so we can agree on the
   shape before you write code.
2. Run the full gate locally. It is the same one CI runs:

   ```bash
   ./gradlew check                       # compile, detekt, ktlint, every test, docs-current check
   python3 scripts/verify_doc_includes.py
   ./gradlew publishToMavenLocal
   ```

   The Postgres-backed tests use Testcontainers, so Docker must be running.
3. Update the documentation in the same commit. A change to public API, behaviour,
   configuration properties, schema or version is incomplete until every affected page
   under `docs/`, plus `README.md` and `CHANGELOG.md`, says so. `./gradlew check` fails
   when they drift.
4. Format with `./gradlew spotlessApply`.
5. Adding or upgrading a dependency or Gradle plugin also needs the lockfiles and
   `gradle/verification-metadata.xml` refreshed; [`AGENTS.md`](AGENTS.md) has the
   commands. Review the checksum diff: only the artifacts you changed should move.

## House rules

These are enforced by the build, not by review:

- **No static "now".** No `Instant.now()`, `System.currentTimeMillis()` and the like in
  main source. Time comes from the injected `java.time.Clock`.
- **Tenant-agnostic.** No `tenantId` field or `TenantId` type anywhere in library
  `src/main`. See [`docs/tenancy.md`](docs/tenancy.md).
- **Every public type is documented** under `docs/`, and every configuration property
  is listed in [`docs/reference/configuration.md`](docs/reference/configuration.md).

[`AGENTS.md`](AGENTS.md) has the full build notes, layout and the sharp edges found so
far. Read it before changing the build or an auto-configuration.

## Licence

By contributing you agree that your contribution is licensed under the
[Apache License 2.0](LICENSE).
