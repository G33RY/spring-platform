# OIDC bearer tokens (SPA)

Module: `platform-security` (`hu.gergoimre.platform.security.edge`).

Use this edge when a single-page app or API client signs in with an OIDC provider such
as Auth0, Keycloak or Entra and sends a standard bearer token. On this page you'll
configure the edge, set the required audience, and map your provider's subject to a
caller.

## Configure the edge

```yaml
platform:
  security:
    edge: oidc
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          issuer-uri: https://your-idp.example.com/
          audiences:
            - orders-api
```

platform-security does **not** build a `JwtDecoder` for this edge — Spring Boot's own
resource-server auto-configuration does, from the standard
`spring.security.oauth2.resourceserver.jwt.issuer-uri` property. This edge adds only the
piece Boot can't know: how a verified `Jwt` maps to an `AppPrincipal`.

The base `ClaimsPrincipalConverter` reads the standard OIDC `sub` claim as a human email
and calls `findHumanByEmail` — there is no service-client branch for this edge. Standard
`Authorization: Bearer` header, standard `DefaultBearerTokenResolver`.

## Set the audience

> [!IMPORTANT]
> **`audiences` is required.** With `edge: oidc` and no non-blank audience, the
> application refuses to start, naming
> `spring.security.oauth2.resourceserver.jwt.audiences`.

One identity provider (an Auth0 tenant, a Keycloak realm, an Entra tenant) issues tokens
for many applications, all with the same issuer. Boot checks a token's `aud` claim only
when `spring.security.oauth2.resourceserver.jwt.audiences` is set; without it, a token
your provider issued to any other application would be accepted here.

Set it to the audience your provider puts in tokens for this API (Auth0's API
identifier, the Keycloak client id, the Entra application ID URI).

## Map the subject to a caller

> [!WARNING]
> **`sub` is usually not an email.** Most providers put an opaque, stable user id in
> `sub` (Auth0 `auth0|64f…`, Keycloak and Entra a UUID). `findHumanByEmail` then
> receives that id.

So either key your `PrincipalDirectory` on it, or override
`ClaimsPrincipalConverter.extractPrincipal` to read the claim your provider uses and
supply it in place of the edge's `principalConverter` bean (see
[Overriding beans](overriding-beans.md)). Read an `email` claim only if your provider
verifies it.

For service callers, use your IdP's client-credentials grant: see
[Service-to-service tokens](authentication.md#service-to-service-tokens).

## What happens on failure

A missing or invalid token, a token for another audience, and a valid token for a caller
your `PrincipalDirectory` doesn't know all get the same `401` (`auth.unauthorized`): see
[ProblemDetail rendering](authentication.md#problemdetail-rendering).

## Next steps

- [Choose an authentication edge](authentication.md): implement the `PrincipalDirectory`
  this edge calls, and test it.
- [Replace an auto-configured bean](overriding-beans.md): supply your own
  `principalConverter`.
- [Authorization: API paths and an SPA chain](authorization.md#api-paths-and-an-spa-chain):
  serve the SPA from the same application.
