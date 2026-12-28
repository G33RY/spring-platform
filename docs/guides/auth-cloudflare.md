# Cloudflare Access

Module: `platform-security` (`hu.gergoimre.platform.security.edge`).

Use this edge when a browser app sits behind Cloudflare Access, which signs every request
it lets through. On this page you'll configure the edge, lock the origin to Cloudflare,
and see how a human and a service token are told apart.

## Configure the edge

```yaml
platform:
  security:
    edge: cloudflare
    access:
      team-domain: acme.cloudflareaccess.com
      aud-tag: <your Access application's Audience tag>
```

Cloudflare Access does **not** use `Authorization: Bearer`. It signs a JWT into the
`Cf-Access-Jwt-Assertion` header. The decoder validates the token's issuer
(`https://{team-domain}`) against Access's own JWKS (`{issuer}/cdn-cgi/access/certs`)
and requires `aud-tag` in the token's `aud` claim.

Both properties are required when `edge=cloudflare` — a missing one throws
`IllegalArgumentException` naming the property, at bean-creation time. See the
[configuration reference](../reference/configuration.md#platformsecurity-platform-security)
for every `platform.security.access.*` property.

> [!NOTE]
> For a browser, Access also sets a `CF_Authorization` cookie, which this library never
> reads — but the Access edge does: it validates the cookie and adds the header to every
> request that carries it, including one a foreign page makes the browser send. That is
> why the API chain runs a same-origin check by default on this edge (see
> [Configure the filter chains](security-chains.md#cross-site-requests)).

## Make Cloudflare the only way in

> [!WARNING]
> The edge verifies the Access token on every request, so reaching the origin directly
> authenticates no one. Still, lock the origin to Cloudflare: run it behind a Cloudflare
> Tunnel (`cloudflared`) with no public port, or accept only Cloudflare's IP ranges and
> turn on Authenticated Origin Pulls.

Then a stolen token can only be used through Cloudflare, where Access applies its
policies again, instead of directly against the origin until the token expires.

## Human vs. service token

Not a separate header or audience check — distinguished by claim shape. A human token
carries an `email` claim; a Cloudflare Access **service token** ("Application token")
carries an empty `sub` and a `common_name` claim (the client id) instead:

```kotlin
class CloudflareAccessPrincipalConverter(directory: PrincipalDirectory) : ClaimsPrincipalConverter(directory) {
    override fun extractPrincipal(jwt: Jwt, directory: PrincipalDirectory): AppPrincipal? = when {
        jwt.hasClaim("email") -> directory.findHumanByEmail(jwt.getClaimAsString("email"))
        jwt.hasClaim("common_name") -> directory.findServiceClient(jwt.getClaimAsString("common_name"))
        else -> null
    }
}
```

A calling service mints an Access "service token" and goes through the same header
pipeline, routed to `PrincipalDirectory.findServiceClient` (see
[Service-to-service tokens](authentication.md#service-to-service-tokens)).

## What happens on failure

A missing or invalid token, and a valid token for a caller your `PrincipalDirectory`
doesn't know, all get the same `401` (`auth.unauthorized`): see
[ProblemDetail rendering](authentication.md#problemdetail-rendering).

## Next steps

- [Choose an authentication edge](authentication.md): implement the `PrincipalDirectory`
  this edge calls, and test it.
- [Cloudflare Access + Google mobile](auth-composite.md): add a mobile app on the same
  deployment.
- [Configure the filter chains](security-chains.md#cross-site-requests): the same-origin
  check this edge turns on.
