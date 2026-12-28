package hu.gergoimre.platform.security.edge

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import hu.gergoimre.platform.observability.test.MutableClock
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.core.io.ClassPathResource
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import java.time.Clock
import java.time.Instant
import java.util.Date

private const val DEV_JWK_PATH = "platform/security/dev/local-edge.jwk.json"
private const val CLIENT_A = "web-client.apps.googleusercontent.com"
private const val CLIENT_B = "mobile-client.apps.googleusercontent.com"
private const val SUBJECT = "alice@example.com"

/**
 * Exercises [googleIdentityValidator] against a decoder built exactly like
 * [CompositeEdgeConfiguration]'s, minus the network JWKS fetch: [trustedKey]'s public
 * half stands in for Google's published key, the same committed dev key
 * [LocalEdgeConfiguration] signs with stands in for Google's private key.
 */
class GoogleIdentityValidatorTest {
    private val trustedKey: RSAKey =
        RSAKey.parse(ClassPathResource(DEV_JWK_PATH).inputStream.bufferedReader().readText())
    private val untrustedKey: RSAKey = RSAKeyGenerator(2048).keyID("untrusted").generate()

    private val decoder =
        NimbusJwtDecoder.withPublicKey(trustedKey.toRSAPublicKey()).build().apply {
            setJwtValidator(googleIdentityValidator(setOf(CLIENT_A, CLIENT_B), Clock.systemUTC()))
        }

    @Test
    fun `accepts a token with a recognized issuer, an accepted audience, valid signature and not expired`() {
        val token = sign(trustedKey, issuer = "https://accounts.google.com", audience = CLIENT_A)

        assertThat(decoder.decode(token).subject).isEqualTo("alice@example.com")
    }

    @Test
    fun `accepts the scheme-less google issuer form too`() {
        val token = sign(trustedKey, issuer = "accounts.google.com", audience = CLIENT_A)

        assertThat(decoder.decode(token)).isNotNull()
    }

    @Test
    fun `accepts any configured audience, not just the first`() {
        val token = sign(trustedKey, issuer = "https://accounts.google.com", audience = CLIENT_B)

        assertThat(decoder.decode(token)).isNotNull()
    }

    @Test
    fun `rejects a token with the wrong issuer`() {
        val token = sign(trustedKey, issuer = "https://evil.example.com", audience = CLIENT_A)

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `rejects a token with an audience outside the configured set`() {
        val token = sign(trustedKey, issuer = "https://accounts.google.com", audience = "some-other-client")

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `rejects an expired token`() {
        val token =
            sign(
                trustedKey,
                issuer = "https://accounts.google.com",
                audience = CLIENT_A,
                expiresAt = Instant.EPOCH.plusSeconds(1),
            )

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `judges expiry by the injected clock, not the system clock`() {
        val frozen = MutableClock().apply { fixedAt(Instant.parse("2020-01-01T00:00:00Z")) }
        val frozenDecoder =
            NimbusJwtDecoder.withPublicKey(trustedKey.toRSAPublicKey()).build().apply {
                setJwtValidator(googleIdentityValidator(setOf(CLIENT_A), frozen))
            }
        val token =
            sign(
                trustedKey,
                issuer = "https://accounts.google.com",
                audience = CLIENT_A,
                issuedAt = Instant.parse("2020-01-01T00:00:00Z"),
                expiresAt = Instant.parse("2020-01-01T01:00:00Z"),
            )

        assertThat(frozenDecoder.decode(token).subject).isEqualTo("alice@example.com")
    }

    @Test
    fun `rejects a token whose email Google has not verified`() {
        val token = sign(trustedKey, emailVerified = false)

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `rejects a token that does not say whether its email is verified`() {
        val token = sign(trustedKey, emailVerified = null)

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `accepts email_verified sent as the string true, as Google sometimes does`() {
        val token = sign(trustedKey, emailVerified = "true")

        assertThat(decoder.decode(token).subject).isEqualTo("alice@example.com")
    }

    @Test
    fun `rejects email_verified sent as the string false`() {
        val token = sign(trustedKey, emailVerified = "false")

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `rejects a token with a bad signature`() {
        val token = sign(untrustedKey, issuer = "https://accounts.google.com", audience = CLIENT_A)

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
    }

    private fun sign(
        key: RSAKey,
        issuer: String = "https://accounts.google.com",
        audience: String = CLIENT_A,
        issuedAt: Instant = Instant.now(),
        expiresAt: Instant = issuedAt.plusSeconds(3600),
        emailVerified: Any? = true,
    ): String {
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(SUBJECT)
                .claim("email", SUBJECT)
                .claim("email_verified", emailVerified)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .build()
        val header = JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build()
        val signedJwt = SignedJWT(header, claims)
        signedJwt.sign(RSASSASigner(key))
        return signedJwt.serialize()
    }
}
