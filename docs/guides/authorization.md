# Protect endpoints with permissions

Module: `platform-security` (`hu.gergoimre.platform.security.authz`).

A raw `@PreAuthorize` string is unchecked, so a typo'd authority reaches a customer.
`@HasAuthority` is the same check plus a boot-time catalogue check that fails your
build's smoke test instead.

Once a request has an `AppPrincipal` (see [Authentication](authentication.md)), on this
page you'll require an authority on an endpoint, declare your permission catalogue, let
`PermissionRegistry` check it at boot, and test a forbidden caller. The filter chains
themselves are on [Configure the filter chains](security-chains.md).

## `@HasAuthority`

```kotlin
@RestController
@RequestMapping("/api/v1")
class GreetingController {
    @GetMapping("/greeting")
    @HasAuthority("app:greeting:read")
    fun greeting(principal: AppPrincipal): GreetingResponse = GreetingResponse("Hello, ${principal.subject}")
}
```

`@HasAuthority("app:greeting:read")` **is** `@PreAuthorize("hasAuthority('app:greeting:read')")`
— no custom `AuthorizationManager`, no per-call SpEL. It can target a method or an
entire class (every endpoint in the class then requires that authority). An endpoint
with no `@HasAuthority` still requires authentication (default-deny — see below), just
no specific authority.

### Declaring your permission catalogue

```kotlin
enum class AppPermission(override val authority: String) : Permission {
    GREETING_READ("app:greeting:read"),
}

@Configuration
class AppPermissionsConfiguration {
    @Bean
    fun appPermissions(): PermissionSet = PermissionSet(AppPermission.entries)
}
```

`Permission` (one property, `authority: String`) lives in `platform-core` — no instances
ship with the library. Each module or app declares its own catalogue as a typed enum
implementing it, and exposes it as a `PermissionSet` bean. Every `PermissionSet` bean in
the context is collected at boot.

## `PermissionRegistry`

### What it validates

`PermissionRegistry` is an `ApplicationRunner` — it runs before the application is
marked ready, so a failing check never serves a single request. It validates **two**
directions:

1. **Every authority in `role_permissions` is declared.** If a role grants an authority
   no `PermissionSet` bean declares:
   ```
   Unknown authorities in role_permissions: [test:unknown]
   ```
2. **Every `@HasAuthority` on a mapped endpoint is declared** (checked on the method,
   and — for a class-level annotation — on the declaring bean's type):
   ```
   Endpoints require undeclared authorities: [test:unmapped]
   ```

It does **not** check the reverse: a declared permission no role currently grants is
fine — roles are composed in an admin screen after deploy, so an unused-so-far
permission is a normal, expected state right after adding a feature.

### Configuration

No property — `PermissionRegistry` is unconditional whenever `platform-security` is on
the classpath (override the bean with `@ConditionalOnMissingBean` if you need to
customize it).

### Behaviour under failure

Both checks throw `IllegalStateException` from `run()` — the Spring context fails to
start, with the exact message above. There is no partial-start / degraded mode.

## The roles schema — how an app composes roles

```sql
CREATE TABLE roles (name text PRIMARY KEY, description text NOT NULL, system boolean NOT NULL DEFAULT false);
CREATE TABLE role_permissions (role_name text NOT NULL REFERENCES roles (name) ON DELETE CASCADE, authority text NOT NULL, PRIMARY KEY (role_name, authority));
CREATE TABLE user_roles (subject text NOT NULL, role_name text NOT NULL REFERENCES roles (name), PRIMARY KEY (subject, role_name));
```

Full column reference: [`docs/reference/schema.md`](../reference/schema.md#roles--role_permissions--user_roles-platform-security).

> [!IMPORTANT]
> This schema is read **only at boot**, by `PermissionRegistry`'s consistency check —
> nothing in `platform-security` joins `user_roles`/`role_permissions` at request time to
> compute a caller's live authorities.

If you want these tables to be the actual source of `AppPrincipal.authorities`, your own
[`PrincipalDirectory`](authentication.md#principaldirectory--you-implement-this)
implementation must query them itself (directly, or through your own cached read model).
The library only uses them to catch a typo or a stale reference before it reaches
production.

## `PlatformSecurityArchRules`

Shipped in `platform-security`'s `testFixtures` — two structural rules you can run
against your **own** application's compiled classes, the same way the library runs them
against itself. The real file from
[`examples/single-tenant`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/ArchitectureTest.kt)
— substitute your own package for `hu.gergoimre.platform.examples.singletenant`:

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/ArchitectureTest.kt -->
```kotlin
package hu.gergoimre.platform.examples.singletenant

import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import hu.gergoimre.platform.security.test.PlatformSecurityArchRules
import org.junit.jupiter.api.Test

/** The pattern a consuming project follows: run the published rules over its own classes. */
class ArchitectureTest {
    private val classes =
        ClassFileImporter()
            .withImportOption(ImportOption.DoNotIncludeTests())
            .importPackages("hu.gergoimre.platform.examples.singletenant")

    @Test
    fun `no JWT type leaks outside an edge package`() {
        PlatformSecurityArchRules.jwtStaysAtTheEdge.check(classes)
    }

    @Test
    fun `no raw PreAuthorize outside an authz package`() {
        PlatformSecurityArchRules.noRawPreAuthorize.check(classes)
    }
}
```

| Rule | Enforces | Because |
| --- | --- | --- |
| `jwtStaysAtTheEdge` | No class outside a package with an `edge` segment (`..edge..`) depends on any `org.springframework.security.oauth2..` type. | Only the edge adapter should know how callers authenticate. |
| `noRawPreAuthorize` | No class outside a package with an `authz` segment (`..authz..`) depends on `@PreAuthorize`/`@PostAuthorize`. | A raw `@PreAuthorize` bypasses `PermissionRegistry`'s catalogue check — always use `@HasAuthority`. |

Add the dependency and match the same package-naming convention (put your edge
implementations under a package segment literally named `edge`, your authorization code
under `authz`) for these rules to mean anything against your own code:

```kotlin
testImplementation(testFixtures("hu.gergoimre.platform:platform-security:<version>"))
```

## Testing it

`examples/single-tenant`'s `reporting-service` principal holds `app:greeting:read` but
not `app:orders:charge` (see [`InMemoryPrincipalDirectory`](authentication.md#principaldirectory--you-implement-this))
— [`OrdersControllerTest`](../../examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt)
uses exactly that to prove a valid-but-under-permissioned caller gets `403`:

<!-- include: examples/single-tenant/src/test/kotlin/hu/gergoimre/platform/examples/singletenant/OrdersControllerTest.kt#L95-L108 -->
```kotlin
    @Test
    fun `a caller without the charge authority is forbidden`() {
        val token = localTokenMinter.mintForService("reporting-service")

        val response = charge("4", token, """{"amount":1000}""", UUID.randomUUID().toString())

        assertThat(response.status).isEqualTo(HttpStatus.FORBIDDEN)
        assertThat(response.responseBody).contains("auth.forbidden")
        // @HasAuthority is method security: the denial is an AccessDeniedException thrown
        // inside the controller call, rendered by FrameworkExceptionHandler.onDenied() -
        // not by this app's CustomAccessDeniedConfiguration override, which only applies
        // to a denial at the filter-chain level. See CustomAccessDeniedConfigurationTest
        // and docs/guides/overriding-beans.md.
    }
```

See [`PlatformSecurityIntegrationTest`](../../platform-security/src/test/kotlin/hu/gergoimre/platform/security/PlatformSecurityIntegrationTest.kt)
for the library's own full-chain test, and [Testing](../testing.md) for the general
pattern.

## Gotchas

> [!WARNING]
> `@HasAuthority`'s value is a plain string, not a typed `Permission` reference — a
> Kotlin/Java annotation attribute can't be an interface type. Safety comes entirely
> from `PermissionRegistry`'s boot-time check, not from the compiler.

- If you inject `RequestMappingHandlerMapping` yourself (as `PermissionRegistry` does),
  qualify it: `@Qualifier("requestMappingHandlerMapping")`. Actuator's
  `@ControllerEndpoint` support registers a second bean of the same type
  (`controllerEndpointHandlerMapping`), which otherwise makes the injection ambiguous.
- Widening `permitted-endpoints` on the management chain is a real security decision:
  see [Configure the filter chains](security-chains.md#management-port).

## Next steps

- [Configure the filter chains](security-chains.md): the API chain, CORS, cross-site
  requests and the management port.
- [Choose an authentication edge](authentication.md): where the caller's authorities
  come from.
- [Test your application](../testing.md): the general integration-test pattern.
