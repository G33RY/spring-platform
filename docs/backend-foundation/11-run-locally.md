# 11. Run locally

**Step 11 of 14.** This page sets up Compose, the task runner and the Dockerfile, and gives the deploy order.

**`compose.yaml`**

```yaml
services:
  db:
    image: postgres:18-alpine
    environment: { POSTGRES_DB: {{name}}, POSTGRES_USER: app_owner, POSTGRES_PASSWORD: app_owner }
    ports: ["5432:5432"]
    volumes: [dbdata:/var/lib/postgresql]   # 18+ keeps its data under /var/lib/postgresql/18/docker: mount the parent
    # over TCP: the image's first-start init server listens on the socket only, so this stays unhealthy until the real server is up
    healthcheck: { test: ["CMD", "pg_isready", "-h", "localhost", "-U", "app_owner"], interval: 2s, retries: 30 }
  codegen:
    image: postgres:18-alpine
    environment: { POSTGRES_DB: codegen, POSTGRES_USER: codegen, POSTGRES_PASSWORD: codegen }
    ports: ["5433:5432"]
    tmpfs: [/var/lib/postgresql]
    healthcheck: { test: ["CMD", "pg_isready", "-h", "localhost", "-U", "codegen"], interval: 2s, retries: 30 }
volumes: { dbdata: {} }
```

**`Taskfile.yml`**

```yaml
version: "3"
tasks:
  up:      { cmds: ["docker compose up -d --wait"] }
  run:     { deps: [up], cmds: ["./gradlew :app:bootRun --args='--spring.profiles.active=local'"] }
  test:    { deps: [up], cmds: ["./gradlew check"] }
  fmt:     { cmds: ["./gradlew spotlessApply"] }
  token:   { cmds: ["curl -s 'localhost:8080/dev/token?email={{.EMAIL}}' | jq -r .token"], vars: { EMAIL: '{{.EMAIL | default "admin@local"}}' } }
  jobs:    { cmds: ["docker compose exec db psql -U app_owner -d {{name}} -c 'SELECT job_name, status, started_at, finished_at, error FROM job_run ORDER BY started_at DESC LIMIT 20'"] }
```

**`Dockerfile`**

```dockerfile
FROM eclipse-temurin:25-jre-alpine AS runtime
RUN addgroup -S app && adduser -S app -G app
WORKDIR /app
COPY app/build/libs/app.jar app.jar
USER app
EXPOSE 8080 8081
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseZGC -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "app.jar"]
```

Deploy order: migration job ([§4](04-database.md)) → rollout → readiness on `/actuator/health/readiness`. Never run migrations from the app's own startup outside `local`.

## Next steps

- [12. Multi-tenant add-on](12-multi-tenant.md): what `{{tenancy}} = multi` adds.
- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Deploy and operate](../operations.md): the migrate-as-job step and the operator endpoints.
