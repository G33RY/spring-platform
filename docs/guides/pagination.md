# Page through results

Module: `platform-core` (`hu.gergoimre.platform.core.paging`).

Offset pagination (`?page=3&size=20`) breaks under concurrent writes and slows down at
large offsets. Keyset pagination encodes "where I left off" (typically the last row's
sort key and id) into an opaque token the client echoes back.

On this page you'll encode and decode that token with `Cursor`/`CursorCodec`, which
HMAC-signs it so a client can never construct or tamper with one, and rotate its key.

## How

```kotlin
val codec = CursorCodec(currentKey = signingKeyBytes)

// Producing a cursor after the last row of a page:
val cursor = codec.encode(mapOf("createdAt" to lastRow.createdAt.toString(), "id" to lastRow.id.toString()))
// cursor.token is an opaque string — safe to hand back as "nextCursor"

// Consuming a client-supplied cursor on the next request:
val values = codec.decode(Cursor(request.cursorParam))
val createdAt = Instant.parse(values.getValue("createdAt"))
val id = values.getValue("id")
// use (createdAt, id) as the keyset seek predicate in your query
```

The token is `<base64url(payload)>.<base64url(hmac-sha256-signature)>` — the payload is
just your map, URL-encoded — but nothing inspects `token` directly outside `CursorCodec`.
Treat `Cursor` as opaque.

## Configuration

`CursorCodec` is constructed directly, not auto-configured — supply your own signing
key (a `ByteArray`, e.g. from a secret manager or configuration property you control).
Every key, current and previous, must be **at least 32 bytes** of random data; a shorter
or empty one throws `IllegalArgumentException` when the codec is built, naming the key
and its length. Generate one with `openssl rand -base64 32` and decode it:

```kotlin
@Bean
fun cursorCodec(@Value("\${app.pagination.signing-key}") key: String): CursorCodec =
    CursorCodec(currentKey = Base64.getDecoder().decode(key))
```

[`examples/invoicing`](../../examples/invoicing) does the same with key rotation and a
startup error that names its own property.

### Key rotation

```kotlin
// Old codec, currently signing:
val v1 = CursorCodec(currentKey = keyV1)

// Rotate: promote a new key, keep the old one for verification only
val v2 = CursorCodec(currentKey = keyV2, previousKeys = listOf(keyV1))
```

`encode` always signs with `currentKey` only. `decode` verifies against `currentKey`
first, then every `previousKeys` entry in order — so cursors already handed to clients
under the old key keep working through the rotation window. Once every in-flight cursor
has had time to expire, drop the retired key from `previousKeys` entirely; any cursor
still signed only with that key then permanently fails to verify.

## Behaviour under failure

Every failure path throws `platform-core`'s `InvalidCursorException` — a
`PlatformException` with `ErrorType` code `paging.invalid_cursor`, status `400` — never
a raw exception type:

- A malformed token (not exactly two `.`-delimited parts, or invalid base64).
- A signature that matches none of the known keys (tampered, or a completely unrelated
  string).
- A malformed payload after successful signature verification (a segment with no `=`).

Because `InvalidCursorException` is a `PlatformException`, [`FrameworkExceptionHandler`](errors-and-problems.md)
renders it as `400` automatically — no special handling needed in your controller.

> [!WARNING]
> **A cursor is bound to nothing but the key.** It carries no caller, no endpoint and no
> expiry: a client can share it, replay it as often as it likes, and send it to any
> endpoint whose codec uses the same key. The signature only proves your server issued
> it.

If a cursor must be tied to a user, a query or a time, put that in the values you encode
and check it after `decode` (or use a different key per endpoint).

There is **no expiry mechanism** in `CursorCodec` itself — "malformed or expired" in its
KDoc is describing how you might use `InvalidCursorException` for a cursor your own code
has separately decided is too old (e.g. by embedding a timestamp in the payload and
checking it yourself), not a feature the codec implements.

## Testing it

```kotlin
val codec = CursorCodec(currentKey = ByteArray(32) { it.toByte() }) // any 32+ bytes in a test
val cursor = codec.encode(mapOf("id" to "42"))
assertThat(codec.decode(cursor)).isEqualTo(mapOf("id" to "42"))

// tampering:
val tampered = Cursor(cursor.token.substringBefore('.') + "." + otherCursor.token.substringAfter('.'))
assertThatThrownBy { codec.decode(tampered) }.isInstanceOf(InvalidCursorException::class.java)
```

## Gotchas

- `CursorCodec` does not defensively copy the `ByteArray` keys you pass it — don't mutate
  a key array in place after constructing the codec, or signing/verification behavior
  changes unexpectedly underneath you.
- The empty map round-trips to an empty token payload — encoding `emptyMap()` is valid
  and useful as a "first page" sentinel if your API wants one.
- Reserved characters (`&`, `=`, `.`, `/`, spaces) inside your keyset values round-trip
  correctly — they're URL-encoded as part of the payload, not passed through raw.

## Next steps

- [Return errors as problem details](errors-and-problems.md): how `InvalidCursorException`
  reaches the client as a `400`.
- [Make a POST safe to retry](idempotency.md): the next request-handling feature.
- [Test your application](../testing.md): the general test patterns.
