# 03. Configuration

**Step 3 of 14.** This page sets up `application.yml` and its local and test profiles.

**`app/src/main/resources/application.yml`**

```yaml
spring:
  application.name: {{name}}
  main.banner-mode: off
  datasource:
    url: ${DB_URL}
    username: ${DB_USER}          # runtime role: app_rw (§4) — never the migration owner
    password: ${DB_PASSWORD}
    hikari: { maximum-pool-size: 10, connection-timeout: 5000 }   # a running job holds one extra connection for its lock (§8)
  flyway:
    enabled: true                 # validates only; migrate runs as a job (§4)
    validate-on-migrate: true
    baseline-on-migrate: true     # the libraries' tables exist before the app's first migration; baseline is version 1, below every timestamped app version
    baseline-version: 1
    locations: classpath:db/migration
  modulith:
    events:
      completion-mode: archive
      republish-outstanding-events-on-restart: false   # unsafe with several instances; the staleness monitor and §7's resubmission job recover instead
      staleness: { published: 5m, processing: 15m, resubmitted: 5m }   # a publication stuck this long is marked FAILED
      resubmission.abandon-after-attempts: 10                          # then ABANDONED, and §7's alert fires
  threads.virtual.enabled: true
  task.scheduling.shutdown: { await-termination: true, await-termination-period: 30s }
  web.error.include-stacktrace: never
  # Do not set spring.mvc.problemdetails.enabled: platform-web's FrameworkExceptionHandler renders every error.

server:
  shutdown: graceful
  request.header.forwarded.strategy: web-server   # trust X-Forwarded-* from the proxy in front (Boot 4.2: web-server | framework | none)

platform:
  environment: ${APP_ENV:prod}
  clock.zone: UTC                 # zone of the Clock bean and of every job cron (§8), e.g. Europe/Budapest
  security:
    edge: {{edge}}
    management.permitted-endpoints: [health, info, prometheus]   # port 8081 is network-restricted
    schema.management: validate
    # block style on purpose: a ${...} placeholder inside a { } flow mapping fails to parse
    access:
      team-domain: ${CF_ACCESS_TEAM_DOMAIN}
      aud-tag: ${CF_ACCESS_AUD}
    cors:
      allowed-origins: ${CORS_ORIGINS}
      allow-credentials: true
    # csrf.same-origin is on by default for cloudflare/composite: a browser's unsafe-method
    # request from another site is refused with 403 request.cross_site_rejected.
  web:
    idempotency:
      enabled: true
      ttl: 24h
      purge: { enabled: true, retention: 7d, interval: 1h }   # platform-web deletes expired idempotency keys itself
    schema.management: validate   # libraries own their schema; migrate only in the migrate job (§4)

management:
  server.port: 8081
  endpoints.web.exposure.include: health,info,prometheus
  endpoint.health: { probes.enabled: true, show-details: never }
  tracing.sampling.probability: 1.0        # tail sampling happens in the collector
  opentelemetry.tracing.export.otlp.endpoint: ${OTEL_EXPORTER_OTLP_TRACES_ENDPOINT}   # switch export off with management.tracing.export.enabled=false, never with an empty endpoint
  metrics.tags.application: {{name}}

logging:
  structured.format.console: ecs
  level:
    root: INFO
    {{pkg}}: INFO
```

For `{{edge}} = oidc`, replace `access` with `spring.security.oauth2.resourceserver.jwt.issuer-uri` and set `spring.security.oauth2.resourceserver.jwt.audiences` to at least one value, or the application refuses to start; for `composite`, add `platform.security.google.audiences` (see spring-platform's configuration reference).

An application that also serves a browser front end narrows the API chain with `platform.security.api.path-patterns` and declares its own chain for the rest (spring-platform's filter chains guide). That chain must match every request outside the API paths, or the application refuses to start.

**`app/src/main/resources/application-local.yml`**

```yaml
spring:
  datasource: { url: jdbc:postgresql://localhost:5432/{{name}}, username: app_owner, password: app_owner }
  flyway.enabled: true            # local: migrate at boot with the owner role
platform:
  environment: local
  web.schema.management: migrate
  security.schema.management: migrate
  security:
    edge: local
    access: { team-domain: local.cloudflareaccess.com, aud-tag: local }   # unused by the local edge; fills the base file's placeholders
    cors.allowed-origins: ["http://localhost:5173"]
    api.public-paths: ["/dev/token/**"]   # DevTokenController (§5); local profile only
app:
  paging.cursor-key: bG9jYWwtY3Vyc29yLWtleS1sb2NhbC1jdXJzb3Ita2V5LTEyMzQ=   # local only; real environments inject their own
management:
  tracing.export.enabled: false    # no collector locally
  opentelemetry.tracing.export.otlp.endpoint: http://localhost:4318/v1/traces   # unused: export is off
  otlp.metrics.export.enabled: false   # else the OTLP registry logs a failed push to localhost:4318 every minute
  endpoints.web.exposure.include: "*"
logging:
  structured.format.console: ""    # human-readable locally
  level: { {{pkg}}: DEBUG, hu.gergoimre: DEBUG }
```

**`app/src/test/resources/application-test.yml`** — loaded by the test base class's `@ActiveProfiles("test")`

```yaml
spring.datasource:
  url: jdbc:postgresql://localhost/replaced-by-testcontainers   # @ServiceConnection (§9) supplies the real one
  username: app_owner
  password: app_owner
  hikari: { maximum-pool-size: 25, connection-timeout: 15000 }   # one pool shared by every cached test context
platform:
  environment: test
  web.schema.management: migrate
  security:
    edge: local
    schema.management: migrate
    access: { team-domain: test.cloudflareaccess.com, aud-tag: test }   # unused by the local edge
    cors.allowed-origins: ["http://localhost:5173"]
app:
  jobs.enabled: false             # tests run jobs explicitly through JobRunner (§9), never on a timer
  paging.cursor-key: dGVzdC1jdXJzb3Ita2V5LXRlc3QtY3Vyc29yLWtleS0xMjM0    # any 32+ bytes, base64; tests only
management:
  tracing.export.enabled: false
  opentelemetry.tracing.export.otlp.endpoint: http://localhost:4318/v1/traces   # unused: export is off
  otlp.metrics.export.enabled: false   # no collector in tests
```

Every `${VAR}` in the base file needs a value here, or the test context fails on an unresolved placeholder: auto-configuration conditions resolve them strictly.

## Next steps

- [04. Database](04-database.md): the migrations to create, table conventions and the migrate job.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Configuration reference](../reference/configuration.md): every `platform.*` property, its type and default.
