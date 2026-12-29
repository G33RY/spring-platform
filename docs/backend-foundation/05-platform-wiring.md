# 05. Platform wiring

**Step 5 of 14.** This page sets up the beans and classes the libraries ask the project for.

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

**`platform/ModuleMetadata.kt`** — every module may use platform's sub-packages and the jOOQ code generated into `platform.generated`

```kotlin
package {{pkg}}.platform

import org.springframework.modulith.ApplicationModule
import org.springframework.modulith.PackageInfo

@PackageInfo
@ApplicationModule(displayName = "Platform", type = ApplicationModule.Type.OPEN)
class ModuleMetadata
```

`platform` is the one module every other module may depend on (`allowedDependencies = ["platform"]`, [§6](06-domain-module.md)). It is OPEN because its sub-packages (`jobs`, `mail`, `generated.jooq`) are what modules use; a closed module would expose only the types directly in `{{pkg}}.platform`. It never depends on a domain module.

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
        if (authorities.isEmpty()) return null            // unknown user -> 401 from the library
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

**`platform/security/DevTokenController.kt`** — local profile only; `platform.security.api.public-paths` in `application-local.yml` ([§3](03-configuration.md)) opens it on the API chain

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

**`platform/security/LocalUsersRunner.kt`** — local profile only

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

The local-only classes stay in `platform.security`; the [§9](09-tests.md) coverage test excludes `/dev/**`. The public path is only ever set in `application-local.yml`, and the controller only exists under the `local` profile, so neither reaches a deployed environment.

Expired idempotency keys need no project code: `platform.web.idempotency.purge.enabled: true` ([§3](03-configuration.md)) makes platform-web delete them on its own schedule.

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

## Next steps

- [06. Domain module](06-domain-module.md): One module's API, service, repository, controller and tests.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Choose an authentication edge](../guides/authentication.md): the `PrincipalDirectory` contract in full.
