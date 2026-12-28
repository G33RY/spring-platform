# Build your first endpoint

Ten minutes from zero to a running, authenticated endpoint. You'll add the libraries,
write one endpoint with one permission, start the app against Postgres and call it with a
local dev token.

This walks through what [`examples/single-tenant`](../examples/single-tenant) already
does. Clone it directly if you'd rather start from a working app than type along.

> [!IMPORTANT]
> **Requirements:** Java 21 or newer, Spring Boot 4.2.x and Kotlin 2.5 or newer. The
> artifacts are compiled to Java 21 bytecode against Boot 4.2.1.

## 1. The repository

Every module is published to Maven Central, so `mavenCentral()` is all you need:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
```

## 2. Add the dependencies

```kotlin
// build.gradle.kts
dependencies {
    implementation(platform("hu.gergoimre.platform:platform-bom:1.0.0"))
    implementation("hu.gergoimre.platform:platform-core")
    implementation("hu.gergoimre.platform:platform-web")
    implementation("hu.gergoimre.platform:platform-security")
    implementation("hu.gergoimre.platform:platform-observability")

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-jdbc")
    implementation("org.flywaydb:flyway-database-postgresql")
    runtimeOnly("org.postgresql:postgresql")
}
```

`platform-bom` pins every module to the same version, so the modules carry none of their
own (see the [module dependency matrix](reference/api.md#module-dependency-matrix) for exactly
what each one needs).

## 3. Two property files

Settings every environment shares go in `application.yml`. The local development edge
goes in `application-local.yml`, which Spring reads only with the `local` profile on, so
a deployed jar can never pick it up by accident.

```yaml
# application.yml
spring:
  application:
    name: my-app
  datasource:
    url: jdbc:postgresql://localhost:5432/my_app
    username: postgres
    password: postgres
  flyway:
    enabled: false   # this app has no migrations of its own yet

platform:
  security:
    schema:
      management: migrate
  web:
    schema:
      management: migrate

management:
  server:
    port: 8081
  endpoints:
    web:
      exposure:
        include: health,info
```

```yaml
# application-local.yml
platform:
  security:
    edge: local
```

Turn the profile on for local runs only, in `build.gradle.kts`:

```kotlin
tasks.bootRun {
    systemProperty("spring.profiles.active", "local")
}
```

`edge: local` gets you a real, signed-JWT local dev flow with zero external identity
provider. See [Choose an authentication edge](guides/authentication.md) when you're ready
to point at Cloudflare Access or an OIDC provider instead.

## 4. One controller, one permission

```kotlin
enum class AppPermission(override val authority: String) : Permission {
    GREETING_READ("app:greeting:read"),
}

@Configuration
class AppPermissionsConfiguration {
    @Bean
    fun appPermissions(): PermissionSet = PermissionSet(AppPermission.entries)
}

@RestController
@RequestMapping("/api/v1")
class GreetingController {
    @GetMapping("/greeting")
    @HasAuthority("app:greeting:read")
    fun greeting(principal: AppPrincipal): GreetingResponse = GreetingResponse("Hello, ${principal.subject}")
}

data class GreetingResponse(val message: String)
```

## 5. Provision yourself as a caller

```kotlin
@Component
class InMemoryPrincipalDirectory : PrincipalDirectory {
    override fun findHumanByEmail(email: String): AppPrincipal? =
        if (email == "demo@example.com") {
            AppPrincipal(subject = email, kind = PrincipalKind.HUMAN, authorities = setOf(AppPermission.GREETING_READ.authority))
        } else {
            null
        }

    override fun findServiceClient(clientId: String): AppPrincipal? = null
}
```

`platform-security` never provides a `PrincipalDirectory` for you — this hardcoded one
is exactly the shape a real implementation takes, just backed by a database instead of
a `when`.

## 6. Run it

> [!IMPORTANT]
> You need a running Postgres: nothing in the repo starts one automatically.

The quickest option:

```bash
docker run -d --name my-app-db -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=my_app -p 5432:5432 postgres:17-alpine
./gradlew bootRun
```

### You should see

```
... o.f.core.internal.command.DbMigrate    : Migrating schema "public" to version "1 - idempotency"
... o.f.core.internal.command.DbMigrate    : Migrating schema "public" to version "1 - roles"
... o.s.b.w.embedded.tomcat.TomcatWebServer : Tomcat started on port 8080
```

Two tables now exist in `my_app`: `idempotency_keys` (platform-web) and
`roles`/`role_permissions`/`user_roles` (platform-security) — each created by its own
Flyway instance, with its own history table.

## 7. Call it

Local dev tokens are minted by an injected `LocalTokenMinter` bean. The easiest way to
exercise this is the real integration test pattern in
[Testing](testing.md#integration-tests-with-testcontainers), which autowires
`LocalTokenMinter` and calls `mintForHuman("demo@example.com")` directly against a
running test context.

To call the endpoint manually with `curl` instead, print a token from any one-off Spring
context with `localTokenMinter.mintForHuman("demo@example.com")` (e.g. a scratch
`@SpringBootTest` you delete afterward), then:

```bash
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/greeting
```

### You should see

```json
{"message":"Hello, demo@example.com"}
```

## Common first mistakes

| Symptom | Cause | Fix |
| --- | --- | --- |
| Boot fails: `platform.security.edge must be set to one of: [cloudflare, oidc, local, composite]` | `platform.security.edge` unset | Set it — there is no default. |
| Boot fails: `platform.security.edge=local is only permitted with the 'local' or 'test' profile active` | `edge: local` with no `local`/`test` profile active | Run with the `local` profile (`./gradlew bootRun` with the `bootRun` setting above), or select a different edge. |
| Context fails to start with `NoSuchBeanDefinitionException` for `PrincipalDirectory` | No `PrincipalDirectory` bean — every edge configuration requires one as a constructor argument | Implement `PrincipalDirectory` and register it as a bean. |
| `401` on every request, even with a token | Your directory returns `null` for this caller | Confirm the email/client id matches what your directory provisions. |
| Boot fails: `platform-web schema has 1 pending migration(s)... ` | `platform.web.schema.management` defaulted to `validate` against a fresh database | Set `management: migrate` for first boot (or run it as a separate migrate-as-job step). |
| `Idempotency-Key` header seemingly ignored | No `IdempotencyStore` bean (the default `JdbcIdempotencyStore` needs a `JdbcTemplate`, i.e. `spring.datasource.*` configured), or `platform.web.idempotency.enabled=false` | The filter registers only when an `IdempotencyStore` bean exists and idempotency is enabled (default `true`) — check for the `idempotencyKeyFilter` bean. |
| `/actuator/health` returns `401` | `platform.security.management.permitted-endpoints` was set to an empty list | An empty list denies *everything*, including the default probes — see [Configure the filter chains](guides/security-chains.md#management-port). |

More in [Troubleshooting](troubleshooting.md) and [FAQ](faq.md).

## Next steps

- [Concepts](concepts.md): the mental model behind what you just wired.
- [Tour the two example apps](tutorial/example-apps.md): `examples/single-tenant` and
  `examples/multi-tenant`, end to end.
- [Choose an authentication edge](guides/authentication.md): move off the local edge.
