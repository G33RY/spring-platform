# Boot 4.1.1 migration — targeted test evidence

Branch `fm/platform-observability-boot4`, target commit `75f548ee92780f901e08527da5bc5e4c20b9af3b`.

## Jackson 3 grep confirmation

Repo-wide grep for `com.fasterxml.jackson.{databind,core.type,datatype,module}` under
`src/**` (excluding `build/`) returns zero hits. Only remaining `com.fasterxml.jackson`
reference anywhere is `com.fasterxml.jackson.annotation` in
`platform-web/src/main/kotlin/com/g33ry/platform/web/PlatformWebAutoConfiguration.kt`,
matching the stated unavoidable exception (Jackson 3's own databind still depends on
that unchanged annotations artifact).

## Module test runs (each module's own `test` task, real JUnit suites, real
Testcontainers Postgres where used — not mocked)

```
./gradlew :platform-core:test           -> BUILD SUCCESSFUL
./gradlew :platform-observability:test  -> BUILD SUCCESSFUL
./gradlew :platform-web:test            -> BUILD SUCCESSFUL (incl. JdbcIdempotencyStore /
                                            IdempotencyKeyFilter tests against the new
                                            Jackson 3 JsonMapper constructor, and Flyway
                                            schema-ordering tests against real Postgres
                                            via Testcontainers)
./gradlew :platform-security:test       -> BUILD SUCCESSFUL
```

## End-to-end evidence

```
./gradlew :examples:single-tenant:test  -> BUILD SUCCESSFUL
```

This is the strongest end-to-end proof available without a manual `bootRun` session: the
`single-tenant` example is a real Spring Boot application that depends on all four
published artifacts (`platform-core`, `platform-web`, `platform-security`,
`platform-observability`) together, boots Tomcat + a real HikariCP/Postgres
(Testcontainers) datasource, and its `OrdersControllerTest`/`SettingsControllerTest`/
`SingleTenantApplicationTest` exercise real HTTP requests through the idempotency
filter, security chain, and error-handling stack — i.e. all four Boot-4-migrated
libraries wired together and actually serving requests, on Spring Boot 4.1.1.

## Environment note (not a product issue)

Testcontainers initially failed with `DockerClientProviderStrategy` / Ryuk
`InternalServerErrorException: ... mkdir /Users/g33ry/.colima/default/docker.sock:
operation not supported` — this host's Colima Docker socket doesn't support the Ryuk
resource-reaper's bind-mount. Fixed for this test run only by setting `DOCKER_HOST`
to the Colima socket and `TESTCONTAINERS_RYUK_DISABLED=true`; no source or config file
was changed to work around this local-machine quirk.
