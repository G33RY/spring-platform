# Cloudflare Access + Google mobile

Module: `platform-security` (`hu.gergoimre.platform.security.edge`).

Use this edge when one deployment serves an Access-protected browser app and a Capacitor
mobile app that signs in with a Google identity token. On this page you'll configure
both paths, see how each request is routed, and learn why both resolve to the same
person.

## Why this edge exists

A Capacitor mobile WebView loads from `localhost`, so every API call is cross-origin,
and iOS refuses cross-domain cookies regardless of what the server permits. There is no
reliable way for a Capacitor app to present a Cloudflare Access cookie, and Access has
no non-browser per-user flow (its service tokens identify the machine, not the user).

Meanwhile `platform.security.edge` is a single value — one deployment, one edge. The
composite edge lets one deployment serve both: an Access-protected browser app and a
Capacitor app authenticating with a Google-issued identity token, both resolving to the
same person.

## Configure the edge

Selected by `platform.security.edge=composite`, provided by `CompositeEdgeConfiguration`.
`platform.security.google.audiences` is backed by the `GoogleIdentity` nested properties
class.

```yaml
platform:
  security:
    edge: composite
    access:
      team-domain: acme.cloudflareaccess.com
      aud-tag: <your Access application's Audience tag>
    google:
      audiences:
        - <web OAuth client id>.apps.googleusercontent.com
        - <mobile OAuth client id>.apps.googleusercontent.com
```

`platform.security.access.*` is optional under this edge. A deployment with no
Cloudflare Access in front of it at all omits `access.team-domain` (and `aud-tag`) and
authenticates Google tokens only:

```yaml
platform:
  security:
    edge: composite
    google:
      audiences:
        - <web OAuth client id>.apps.googleusercontent.com
        - <mobile OAuth client id>.apps.googleusercontent.com
```

With `access.team-domain` absent, no Cloudflare issuer is registered at all: an incoming
`Cf-Access-Jwt-Assertion` header routes to no decoder and is rejected as an unrecognized
issuer, never trusted unvalidated. If `access.team-domain` is set, `access.aud-tag` is
then required too - a half-configured Access refuses to boot rather than silently
running unvalidated. `google.audiences` is required either way, and must be non-empty.
A missing required value refuses to boot, at bean-creation time.

**Multiple Google audiences**: Google requires a separate native OAuth client for mobile,
distinct from the web client, so tokens legitimately arrive with different `aud` values.
`platform.security.google.audiences` is a list; any configured value is accepted.

## Request the `email` scope

> [!WARNING]
> **Your OAuth client must request the `email` (or `profile`) scope.** Google only
> includes the `email` claim in an ID token when the client explicitly asks for it —
> this is not automatic. Configure the mobile OAuth client's scopes to include `email`
> before wiring up composite auth.

A token minted without that scope is otherwise perfectly valid (correctly signed,
correct issuer, audience in `platform.security.google.audiences`) but carries no `email`
claim. So `CloudflareAccessPrincipalConverter` resolves it to no principal at all: the
caller gets the same `401 Unauthorized` as an entirely unauthenticated request, with
nothing in the response pointing at the cause (see
[`docs/troubleshooting.md`](../troubleshooting.md#401-unauthorized-code-authunauthorized)).

## How each request is routed

On each request:

1. If the `Cf-Access-Jwt-Assertion` header is present and `access.team-domain` is
   configured, it is validated exactly as the `cloudflare` edge validates it (same
   issuer/JWKS/audience checks), by reusing `CloudflareAccessConfiguration`'s own
   decoder. If `access.team-domain` is not configured, the header is rejected instead
   (see above) and step 2 is never reached for that request.
2. Otherwise, if a standard `Authorization: Bearer` token is present, it is validated as
   a Google-issued identity token:
    - issuer must be `https://accounts.google.com` or `accounts.google.com` (Google
      accepts either form);
    - audience must be one of `platform.security.google.audiences`;
    - signature is verified against Google's published keys
      (`https://www.googleapis.com/oauth2/v3/certs`, fetched and cached by the library —
      no manual key rotation), and expiry is checked;
    - `email_verified` must be `true` (anyone can create a Google account showing an
      address they do not own; Google then sends `email_verified: false`, and such a
      token is rejected with a 401).
3. Otherwise, unauthenticated — same as every other edge.

Routing between the two decoders is by the token's own (unverified) `iss` claim — a
routing hint only, since the selected decoder still performs full
signature/issuer/audience/expiry verification. A forged issuer can only route to a
decoder that then rejects the token, never to one that wrongly accepts it.

Only signed tokens are routed: an encrypted (JWE) or unsigned token is a 401 before any
decoder sees it. See `CompositeJwtDecoder`.

## One person, one key: `email`

**Both paths resolve through the same `principalConverter` bean**
(`CloudflareAccessPrincipalConverter`, reused unchanged) **and therefore the same
`PrincipalDirectory.findHumanByEmail`.**

`email` is the identity key this edge treats as authoritative: Access asserts it
directly, and a Google identity token's `email` claim is used the same way. Its `sub`
(an opaque per-account subject id) is never consulted for identity, exactly as the
Cloudflare path never consults `sub` for a human caller.

Keying the two paths on different claims would silently split one person into two
directory entries with two sets of memberships; keying both on `email` is what makes
them the same principal by construction.

This is a new capability, not a replacement — `cloudflare`, `oidc` and `local` are
unaffected; adopt `composite` by changing `platform.security.edge` yourself.

## Next steps

- [Choose an authentication edge](authentication.md): implement the `PrincipalDirectory`
  both paths call, and test it.
- [Cloudflare Access](auth-cloudflare.md): the browser path this edge reuses unchanged.
- [Troubleshooting a 401](../troubleshooting.md#401-unauthorized-code-authunauthorized):
  find out why a valid-looking token is refused.
