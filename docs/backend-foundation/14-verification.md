# 14. Verification

**Step 14 of 14.** This page sets up nothing new: it runs the checks that prove the generated project works.

Run in order after generation; every step must pass before the project is considered created.

1. `docker compose up -d --wait` — returns once both databases' health checks pass. Then `./gradlew spotlessApply` once: the code above is written compactly and ktlint lays it out.
2. `./gradlew :app:jooqCodegen` — `psql` resets the codegen DB, Flyway's command line applies the library and app migrations to it, and `build/generated-src/jooq` contains every table from [§4](04-database.md), [§6](06-domain-module.md) and [§8](08-background-work.md) (including `job_run`, `event_publication`, `event_publication_archive`, `welcome_emails`).
3. `./gradlew spotlessCheck detektMain detektTest` — zero issues.
4. `./gradlew check koverVerify` — Architecture, Modularity, GateAlignment, SecurityCoverage and every module test green; coverage ≥ the configured minimum.
5. `./gradlew :app:bootRun --args='--spring.profiles.active=local'` — boots (an authority missing from every `PermissionSet` would stop it here, named by `PermissionRegistry`); within a minute `task jobs` lists a `SUCCEEDED` run of `account.send-welcome-emails`, and five minutes after boot one of `platform.resubmit-failed-publications`.
6. `curl -s 'localhost:8080/dev/token?email=admin@local'` → token; `POST /api/v1/accounts` without `Idempotency-Key` → 400 `request.idempotency_key_required`; with it → 201; replay → identical 201; `GET` unknown id → 404 with `code=account.not_found`; `PATCH` without `If-Match` → 428; no token → 401 problem.
7. `/actuator/health/readiness` → UP; `/actuator/prometheus` contains `app_job_runs_total`, `app_job_last_success_seconds` and `app_events_abandoned`.
8. Start a second instance on other ports against the same database, with its own `HOSTNAME` → both instances run the jobs (`task jobs` shows both `node_id`s), and no two runs of the same job overlap in time.
    - Each instance keeps its own trigger, so a job can run once per instance per period; that is why every job is idempotent ([§8](08-background-work.md)).
    - Kill one instance with `kill -9` during a run → its advisory lock goes with its connection, and the next run of that job, on either instance, marks the orphaned row `ABORTED` and completes the work.
9. Push a branch → CI green on the first run with no manual steps.

## Next steps

- [Generate a new backend](../kotlin-backend-foundation.md): the inputs, the rules and every page in order.
- [Troubleshooting](../troubleshooting.md): look up an exact error message if a step fails.
