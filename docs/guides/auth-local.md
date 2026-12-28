# Local development

Module: `platform-security` (`hu.gergoimre.platform.security.edge`).

Use this edge on your laptop and in tests, with no identity provider at all: it mints
real signed tokens so every line after the decoder runs as in production. On this page
you'll turn it on, mint tokens, and see the two guards that keep it out of production.

## Turn it on

```yaml
# application-local.yml - read only with the local profile on
platform:
  security:
    edge: local
```

Turn the `local` profile on where you run locally (for example
`tasks.bootRun { systemProperty("spring.profiles.active", "local") }`), never in
packaged configuration.

## Mint a token

```kotlin
@Autowired lateinit var localTokenMinter: LocalTokenMinter

val token = localTokenMinter.mintForHuman("demo@example.com")
val serviceToken = localTokenMinter.mintForService("reporting-service")
```

```bash
curl -H "Authorization: Bearer $TOKEN" http://localhost:8080/api/v1/greeting
```

`LocalTokenMinter` mints **real, signed JWTs** — RS256, with an RSA key the local edge
generates in memory when the application starts (key id `local-edge`). No key ships in
the library, so nothing outside the running application can mint a token it accepts,
and a restart invalidates tokens minted before it.

Tokens use the same claim shape Cloudflare Access produces (`email` for a human, empty
`sub` + `common_name` for a service client), so the local edge reuses
`CloudflareAccessPrincipalConverter` and every line downstream of the decoder runs
identically to production. This is not a bypass: it's the same seam, exercised with a
disposable key.

```kotlin
class LocalTokenMinter(private val signingKey: RSAKey, private val clock: Clock, private val issuer: String, private val audience: String) {
    fun mintForHuman(email: String, ttl: Duration = Duration.ofHours(1)): String
    fun mintForService(clientId: String, ttl: Duration = Duration.ofHours(1)): String
}
```

`issuer`/`audience` come from `platform.security.local.issuer` (default `local-edge`) /
`platform.security.local.audience` (default `local`).

## The profile guard — two independent layers

1. `LocalEdgeConfiguration` itself carries `@Profile("local | test")` — the bean simply
   doesn't exist outside those profiles.
2. `EdgeConfigurationGuard` runs in **every** profile and independently refuses to boot:

   ```
   platform.security.edge=local is only permitted with the 'local' or 'test' profile active - refusing to boot with active profiles [production]
   ```

Both exist so a copy-pasted local config can never reach production silently.

> [!CAUTION]
> Keep `edge: local` in `application-local.yml` (a profile-specific file), never in the
> `application.yml` every environment reads, and leave `spring.profiles.active` out of
> packaged configuration: turn the profile on where you run locally, for example
> `tasks.bootRun { systemProperty("spring.profiles.active", "local") }` in
> `build.gradle.kts`.

## Next steps

- [Choose an authentication edge](authentication.md): implement the `PrincipalDirectory`
  your local callers resolve through.
- [Test your application](../testing.md): use `LocalTokenMinter` in integration tests.
- [Build your first endpoint](../getting-started.md): the tutorial that runs on this
  edge.
