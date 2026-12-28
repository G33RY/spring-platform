# Keyset pagination (`Cursor` / `CursorCodec`)

Module: `platform-core` (`hu.gergoimre.platform.core.paging`).

## Why

Offset pagination (`?page=3&size=20`) breaks under concurrent writes — rows shift
between pages, and large offsets get slow. Keyset pagination instead encodes "where I
left off" (typically the last row's sort key and id) into an opaque token the client
echoes back. `Cursor`/`CursorCodec` gives you that token, HMAC-signed so a client can
never construct or tamper with one, with a built-in key-rotation seam.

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
key (a `ByteArray`, e.g. from a secret manager or configuration property you control):

```kotlin
@Bean
fun cursorCodec(@Value("\${app.pagination.signing-key}") key: String): CursorCodec =
    CursorCodec(currentKey = key.toByteArray(Charsets.UTF_8))
```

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

There is **no expiry mechanism** in `CursorCodec` itself — "malformed or expired" in its
KDoc is describing how you might use `InvalidCursorException` for a cursor your own code
has separately decided is too old (e.g. by embedding a timestamp in the payload and
checking it yourself), not a feature the codec implements.

## Testing it

```kotlin
val codec = CursorCodec(currentKey = "test-key".toByteArray())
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
