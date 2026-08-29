# Overriding any auto-configured bean

Almost every bean spring-platform registers is `@ConditionalOnMissingBean`, scoped
either by **type** or by **name** — the rule of thumb, and why it sometimes has to be by
name, is explained below. This page is the single place that lists every override point
across all four modules, and also lists the beans that are deliberately **not**
overridable this way.

## The rule

- Most beans back off if **any** bean of the same type exists in your context
  (`@ConditionalOnMissingBean` with no arguments) — define your own bean of that type
  and the library's default simply never registers.
- A handful of beans back off only if a bean **of that exact name** exists
  (`@ConditionalOnMissingBean(name = [...])`). This happens whenever the bean's type is
  shared across modules or is meant to coexist with others of the same type — most
  notably `jakarta.servlet.Filter` (platform-web's `idempotencyKeyFilter` and
  platform-observability's `requestContextMdcFilter` are both typed `Filter`) and
  `RequestContextContributor` (multiple are meant to coexist). Type-scoping there would
  mean whichever bean happens to sort first alphabetically silently prevents the other
  from ever registering — the normal case for a real consumer using both modules
  together. Match the bean's exact method name if you need to replace one of these.

## Override table

| Bean | Module | Scope | Replace to... |
| --- | --- | --- | --- |
| `problems` (`Problems`) | web | type | Change every rendered error's shape globally. |
| `frameworkExceptionHandler` | web | type | Replace all exception-handling tiers. |
| `platformJacksonCustomizer` | web | **name** | Change Jackson defaults (null-inclusion, date format, tolerant reader). |
| `appPrincipalArgumentResolver` | web | type | Change how `AppPrincipal` is resolved as a controller argument. |
| `jdbcIdempotencyStore` (`IdempotencyStore`) | web | type, `@ConditionalOnBean(JdbcTemplate::class)` | Swap the idempotency backing store (e.g. Redis). |
| `idempotencyKeyFilter` | web | **name**, plus `@ConditionalOnBean(IdempotencyStore::class)` and `platform.web.idempotency.enabled` | Replace the whole idempotency filter. |
| `platformWebSchemaInitializer` | web | type, `@ConditionalOnClass(Flyway::class)` + `@ConditionalOnBean(DataSource::class)` | Take over platform-web's schema management entirely. |
| `edgeConfigurationGuard` | security | type (but see below) | Cannot be usefully replaced: the class is final and its constructor runs the check. |
| `jdbcRoleAuthorityReader` (`RoleAuthorityReader`) | security | type | Read `role_permissions` from somewhere other than JDBC. |
| `permissionRegistry` | security | type | Replace the boot-time authority-catalogue check. |
| `problemDetailAuthEntryPoint` (`AuthenticationEntryPoint`) | security | type | Change the 401 body shape. |
| `problemDetailAccessDeniedHandler` (`AccessDeniedHandler`) | security | type | Change the 403 body shape. |
| `apiChain` / `managementChain` (`SecurityFilterChain`) | security | **not conditional** — always registered | Add your own `SecurityFilterChain` bean at a different `@Order` slot and a narrower `securityMatcher`; you cannot suppress the built-in chains without excluding `SecurityConfiguration`. |
| `platformSecuritySchemaInitializer` | security | type, `@ConditionalOnClass(Flyway::class)` + `@ConditionalOnBean(DataSource::class)` | Take over platform-security's schema management entirely. |
| `clock` (`Clock`) | observability | type, `@ConditionalOnMissingBean(Clock::class)` | Supply a fixed/mutable clock for tests, or a custom `Clock` implementation. |
| `platformCommonTags` (`MeterRegistryCustomizer<MeterRegistry>`) | observability | type | Change or add common metric tags. |
| `httpServerRequestsSloCustomizer` (`MeterFilter`) | observability | type | Change the HTTP SLO histogram buckets. |
| `observedAspect` | observability | type, `@ConditionalOnClass` (AspectJ) | Replace `@Observed` handling. |
| `principalRequestContextContributor` | observability | **name** | Replace (not just add to) the default MDC contributor. |
| `requestContextMdcFilter` | observability | **name** | Replace the whole MDC filter. |

## Beans that are not `@ConditionalOnMissingBean`

These are registered unconditionally (subject only to their module's activation
conditions). Defining a bean of the same type does not back them off; defining one with
the same **name** is a `BeanDefinitionOverrideException` unless you enable
`spring.main.allow-bean-definition-overriding`.

| Bean | Module | Why it is unconditional |
| --- | --- | --- |
| `appPrincipalWebMvcConfigurer` (`WebMvcConfigurer`) | web | Deliberately additive — it only registers whatever `AppPrincipalArgumentResolver` bean exists, so override the resolver, not the configurer. |
| `apiChain`, `managementChain` (`SecurityFilterChain`) | security | The two chains are the security contract; add a chain at another `@Order`, or exclude `SecurityConfiguration`. |
| `webSchemaOrdering`, `securitySchemaOrdering` (`BeanFactoryPostProcessor`) | web, security | Static ordering post-processors; nothing to customise. |
| `jwtDecoder`, `bearerTokenResolver`, `principalConverter`, and `localTokenMinter` (local edge only) | security | Registered by whichever edge `@Configuration` `platform.security.edge` selects. To change them, select a different edge or exclude that edge configuration and supply all of its beans yourself. |


## Worked example: swapping the idempotency store

```kotlin
@Configuration
class RedisIdempotencyConfiguration {
    @Bean
    fun idempotencyStore(redis: StringRedisTemplate): IdempotencyStore = RedisIdempotencyStore(redis)
}
```

Because `jdbcIdempotencyStore` is `@ConditionalOnMissingBean(IdempotencyStore::class)`,
your bean wins and platform-web's JDBC implementation never registers — the filter
itself is unchanged; it depends only on the `IdempotencyStore` interface.

## Worked example: a custom 403 body

```kotlin
@Configuration
class CustomAccessDeniedConfiguration {
    @Bean
    fun problemDetailAccessDeniedHandler(problems: Problems, objectMapper: ObjectMapper): AccessDeniedHandler =
        AccessDeniedHandler { request, response, _ ->
            val body = problems.of(HttpStatus.FORBIDDEN, "Forbidden", "auth.forbidden") {
                setProperty("supportUrl", "https://support.example.com")
            }
            response.status = HttpStatus.FORBIDDEN.value()
            response.contentType = "application/problem+json"
            objectMapper.writeValue(response.writer, body)
        }
}
```

Reuse the injected `Problems` bean so your override still produces the same `code`/
`traceId`/`timestamp` shape as every other error in the application.

## Worked example: adding an MDC key without losing the default

Don't override `requestContextMdcFilter` for this — register an *additional*
`RequestContextContributor` bean instead (any name); it's collected alongside the
library's default automatically:

```kotlin
@Bean
fun tenantContextContributor(): RequestContextContributor =
    RequestContextContributor { request -> mapOf("tenant" to currentTenantId(request)) }
```

See [Observability](observability.md#the-request-context-mdc-filter).

## Gotchas

- Overriding a `@ConfigurationProperties`-backed nested aggregate (e.g.
  `PlatformSecurityProperties.Cors`) on an already-constructed `@Bean @Primary` override
  throws `IllegalStateException: No setter found for property` if any environment key
  exists under that nested prefix — set nested values directly in the constructor call
  in your override, not via `@TestPropertySource`, if you're testing this pattern.
- A bean you override must still satisfy every downstream `@ConditionalOnBean`/
  `@AutoConfigureAfter` relationship the library expects — e.g. replacing `IdempotencyStore`
  doesn't change that `idempotencyKeyFilter` still requires one to exist.
