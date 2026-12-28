# Deploy and operate

Running a spring-platform-based application in production. On this page you'll migrate
as a separate job, lock down the management port, monitor metrics, logs and traces, and
fix common problems from the runbook.

## Deploying

### Migrate-as-job

Run schema migration as its own step before rolling out new application instances —
**not** as part of normal application boot, where a fleet of replicas would all race to
migrate at once:

```bash
java -jar app.jar --platform.web.schema.management=migrate --platform.security.schema.management=migrate --spring.main.web-application-type=none
```

In this non-web run the security edge, its filter chains, `PermissionRegistry` and the
`Idempotency-Key` filter are not created (they serve HTTP requests only), so it needs no
`platform.security.edge` or other edge configuration; `@HasAuthority` method security stays on.

(Or your own Kubernetes `Job`/init-container equivalent.) Then deploy the application
proper with both properties left at their `validate` default (or explicitly set) — it
fails fast if the migration step was skipped or partially applied, rather than trying
to migrate under load.

See [Schema migrations](guides/schema-migrations.md) for the exact failure message
`validate` mode produces and the ordering guarantee against your own application's
Flyway.

### Management port

Actuator listens on a **separate port** (`management.server.port`), matched by
`EndpointRequest.toAnyEndpoint()` regardless of which port the request actually arrived
on — Spring Boot does not isolate filter chains per port. Treat this port as
network-restricted (reachable only inside the cluster/VPC, never exposed publicly): the
allow-list (`platform.security.management.permitted-endpoints`, default `[health, info,
prometheus]`) has **no authentication at all** for the endpoints on it.

> [!WARNING]
> **Set `management.server.port`.** Spring Boot does not require it, and without it
> Actuator runs on the application's own port: every endpoint on the allow-list is then
> open to anyone who can reach the API.

`prometheus` is on the default list, and its metrics give request counts and timings per
URL, which show who is using what and when. If the application cannot have a separate,
network-restricted management port, set `permitted-endpoints: [health]`.

```yaml
management:
  server:
    port: 8081
platform:
  security:
    management:
      permitted-endpoints: [health, info, prometheus, metrics]
```

Widening this list is an operator decision, made only for a deployment where the
network restriction genuinely holds.

## Monitoring

### Metrics

| Metric | Source | Meaning |
| --- | --- | --- |
| Every meter, tagged `environment=<platform.environment>` | `platformCommonTags` | Filter/group dashboards by deployment environment. |
| `http.server.requests` | `httpServerRequestsSloCustomizer` + Boot's own web metrics | Histogram buckets at 100ms/500ms/2s in addition to whatever `management.metrics.distribution.*` you've configured — build an SLO burn-rate alert directly off these buckets. |
| Any `@Observed`-annotated method | `ObservedAspect` (requires `spring-boot-starter-aspectj` on your classpath) | Per-operation timing/count, independent of the HTTP layer. |

No idempotency-specific or schema-specific metrics are emitted by this library — instrument
those yourself if you need them (e.g. count `409`/`422` responses via
`http.server.requests`'s own status tag).

### Logs worth alerting on

| Log line (approximate) | Level | Meaning |
| --- | --- | --- |
| `Handled {code}` | INFO | A `PlatformException` was caught and rendered — expected, not an alert condition by itself, but useful for error-rate-by-code dashboards. |
| `Unhandled exception` | ERROR | The 500 catch-all fired — this is the one that should page. The full exception is logged server-side only; never in the client response. |
| `{table} already present with no {history} history table - baselining at version {N}...` | INFO | A schema initializer detected a pre-0.3.0 hand-copied schema and baselined instead of re-running DDL — expected exactly once per database, during the 0.3.0 upgrade. |

Every log line inside a request carries `principal.subject` (when authenticated) plus
whatever additional `RequestContextContributor`s your project registers — see
[Observability](guides/observability.md#the-request-context-mdc-filter) — so
`grep`/log-query by caller works out of the box. That value is usually an email address:
see [Observability](guides/observability.md#the-request-context-mdc-filter) to keep it
out of your logs.

### Traces

100% application-level sampling is the recommended default
(`management.tracing.sampling.probability: 1.0`) — tail sampling happens at your
collector, not here. See [Observability](guides/observability.md#tracing-and-sampling).

## Operator endpoints — curl examples

```bash
# Liveness/readiness (open on the default allow-list, no auth):
curl http://internal-host:8081/actuator/health

# Build/version info (open on the default allow-list, no auth):
curl http://internal-host:8081/actuator/info

# Prometheus scrape target (open on the default allow-list, no auth):
curl http://internal-host:8081/actuator/prometheus

# Anything else on the management port requires authentication and is denied
# unless explicitly added to platform.security.management.permitted-endpoints:
curl http://internal-host:8081/actuator/env
# -> 401 {"code":"auth.unauthorized", ...}
```

## Runbook

| If you see | Do this |
| --- | --- |
| Boot fails with `platform-web schema has N pending migration(s)...` | The migrate-as-job step didn't run, or a new version shipped a new migration file. Run the migrate-as-job step, then redeploy. |
| Boot fails with `platform.security.edge must be set to one of: [...]` | A deployment's config is missing `platform.security.edge`. Fix the config; do not default it to `local` in a real environment — `EdgeConfigurationGuard` will refuse anyway. |
| `/actuator/health` returns `401` from your load balancer's readiness probe | Check `platform.security.management.permitted-endpoints` — an accidentally empty list denies everything, including `health`. |
| A client reports "my retried request got a different result" | Check whether they varied the request body under the same `Idempotency-Key` — that's a `422`, by design (payload-mismatch protection), not a bug. |
| `idempotency_keys` table growing unbounded | Without the scheduled purge a row is evicted only when the *same* scope is retried after expiry. Set `platform.web.idempotency.purge.enabled=true` — see [Idempotency: purging expired keys](guides/idempotency.md#purging-expired-keys). A `WARN` "Purging expired idempotency keys failed" means a run failed and will be retried. |
| A caller with a valid, verified token still gets `401` | They authenticated at the edge but aren't provisioned — your `PrincipalDirectory` returned `null`. Check your user/service-account store, not the token. |
| A caller gets `403` on an endpoint they should have access to | `PermissionRegistry` would have refused to boot if the authority were undeclared — so the caller's `AppPrincipal.authorities` (from your `PrincipalDirectory`) doesn't include the required one. Check role assignment, not the library. |

## Next steps

- [Troubleshooting](troubleshooting.md): exact error message → cause → fix.
- [Run the library's migrations](guides/schema-migrations.md): what the migrate-as-job
  step does.
- [FAQ](faq.md): design-decision questions ("why is there no X").
