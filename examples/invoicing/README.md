# Invoicing: a complete service on spring-platform

A small invoicing API built only on the **published** spring-platform artifacts, the way
your own project uses them: Maven Central, one BOM, Java 21. It is a separate Gradle
build, not part of this repository's main build, so you can copy the folder and start
from it.

## What each file shows

| File | spring-platform feature |
| --- | --- |
| [`InvoiceController.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/InvoiceController.kt) | `@HasAuthority` per endpoint, `AppPrincipal` as a parameter, `@RequiresIdempotencyKey` on the create, ETag + `If-Match` on payment, `@Observed`, Bean Validation rendered as RFC 9457 problems |
| [`InvoiceService.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/InvoiceService.kt) | `Money` arithmetic, the injected `Clock`, `deterministicId` for event ids, signed keyset pagination with `CursorCodec` |
| [`Invoice.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/Invoice.kt) | A typed `Identifier`, the service's own `ErrorType` catalogue and `PlatformException` |
| [`InvoiceRepository.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/InvoiceRepository.kt) | `setIdentifier`/`getIdentifier` with plain JDBC, `Money` stored as `numeric` + currency |
| [`InvoiceEvents.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/InvoiceEvents.kt) | `DomainEvent`s handled after commit |
| [`JdbcPrincipalDirectory.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/JdbcPrincipalDirectory.kt) | `PrincipalDirectory` backed by platform-security's own roles tables |
| [`InvoicePermission.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/InvoicePermission.kt) | The `Permission` catalogue and `PermissionSet` that `PermissionRegistry` checks at startup |
| [`PagingConfiguration.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/PagingConfiguration.kt) | A `CursorCodec` from configuration, with key rotation |
| [`DevTokenController.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/DevTokenController.kt) | `LocalTokenMinter` behind a local-only endpoint, with its own filter chain next to the library's default-deny one |
| [`RequestIdContributor.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/RequestIdContributor.kt) | A `RequestContextContributor` adding a log key to every line of a request |
| [`db/migration`](src/main/resources/db/migration) | The app's own Flyway migrations running after platform-web's and platform-security's |
| [`InvoicingApplicationTest.kt`](src/test/kotlin/hu/gergoimre/platform/examples/invoicing/InvoicingApplicationTest.kt) | End-to-end tests over HTTP: Testcontainers Postgres, `MutableClock`, `LocalTokenMinter` |
| [`ArchitectureTest.kt`](src/test/kotlin/hu/gergoimre/platform/examples/invoicing/ArchitectureTest.kt) | The published `PlatformSecurityArchRules` run over the app |

## Run the tests

Needs Docker (for the Testcontainers Postgres). From the repository root:

```bash
./gradlew -p examples/invoicing test
```

## Run it

```bash
docker run -d --name invoicing-db -e POSTGRES_PASSWORD=postgres -e POSTGRES_DB=invoicing -p 5432:5432 postgres:17-alpine
./gradlew -p examples/invoicing bootRun
```

`bootRun` turns on the `local` profile, and with it
[`application-local.yml`](src/main/resources/application-local.yml): the local
development edge, whose tokens are signed with a key generated when the app starts, and
a placeholder cursor key. A packaged jar sets no profile, so a deployment must choose its
own edge and set `INVOICING_CURSOR_KEY`, or the app refuses to start. The two demo callers come from
[`V202612280002__roles.sql`](src/main/resources/db/migration/V202612280002__roles.sql):
`accountant@example.com` may issue and pay invoices, `auditor@example.com` may only read
them.

```bash
TOKEN=$(curl -s 'http://localhost:8080/dev/token?email=accountant@example.com' | jq -r .token)

curl -s -X POST http://localhost:8080/api/v1/invoices \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $(uuidgen)" \
  -d '{"customer":"ACME Ltd","currency":"EUR","lines":[{"description":"Consulting hour","unitPrice":"120.00","quantity":3}]}'

curl -s http://localhost:8080/api/v1/invoices -H "Authorization: Bearer $TOKEN"
```

`/dev/token` ([`DevTokenController.kt`](src/main/kotlin/hu/gergoimre/platform/examples/invoicing/DevTokenController.kt))
exists only with the `local` profile.
