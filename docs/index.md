# spring-platform documentation

spring-platform is four small Kotlin + Spring Boot libraries that give every backend the
same errors, money, sign-in, permissions, paging, retries and time. The
[README](../README.md) has the 10-minute quick start and the feature map.

## Start here

New to spring-platform? Follow these three steps in order:

1. [Build your first endpoint](getting-started.md): add the libraries, write one
   endpoint and run it.
2. [Read the concepts](concepts.md): what happens to a request, and every term defined
   once.
3. Pick the how-to for your next task from **Guides** below.

<div class="grid cards" markdown>

-   **Start here**

    ---

    Get a running app first, then learn the model.

    - [Build your first endpoint](getting-started.md)
    - [Tour the two example apps](tutorial/example-apps.md)
    - [Generate a new backend](kotlin-backend-foundation.md)
    - [Concepts](concepts.md)

-   **Guides**

    ---

    Short pages named after the task you have.

    - [Return errors as problem details](guides/errors-and-problems.md)
    - [Create and compare amounts](guides/money.md)
    - [Choose an authentication edge](guides/authentication.md)
    - [Protect endpoints with permissions](guides/authorization.md)
    - [Make a POST safe to retry](guides/idempotency.md)

-   **Reference**

    ---

    Plain facts to look up.

    - [Configuration properties](reference/configuration.md)
    - [API](reference/api.md)
    - [Database schema](reference/schema.md)
    - [Error messages (troubleshooting)](troubleshooting.md)

-   **Understand**

    ---

    Why the libraries work the way they do.

    - [Concepts](concepts.md)
    - [Design decisions](adr/0001-design.md)
    - [FAQ](faq.md)
    - [The tenancy rule](tenancy.md)

</div>

## Project history

- [CHANGELOG](../CHANGELOG.md): what changed in each release.
- [AGENTS.md](../AGENTS.md): build, test and release conventions for working *on* this
  repository, not for using it.

## Next steps

- [Build your first endpoint](getting-started.md): the shortest path to a running app.
- [Concepts](concepts.md): the request pipeline and every term, defined once.
- [Configuration reference](reference/configuration.md): every property, its type and
  default.
