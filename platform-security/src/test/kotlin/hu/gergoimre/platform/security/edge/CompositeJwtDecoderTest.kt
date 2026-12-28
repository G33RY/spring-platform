package hu.gergoimre.platform.security.edge

import com.nimbusds.jose.EncryptionMethod
import com.nimbusds.jose.JWEAlgorithm
import com.nimbusds.jose.JWEHeader
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSAEncrypter
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.EncryptedJWT
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import com.nimbusds.jwt.SignedJWT
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder

class CompositeJwtDecoderTest {
    private val cloudflareDecoder = mockk<JwtDecoder>()
    private val googleDecoder = mockk<JwtDecoder>()
    private val decoder =
        CompositeJwtDecoder(
            mapOf(
                "https://team.cloudflareaccess.com" to cloudflareDecoder,
                "https://accounts.google.com" to googleDecoder,
                "accounts.google.com" to googleDecoder,
            ),
        )

    @Test
    fun `routes a token with the cloudflare issuer to the cloudflare decoder`() {
        val token = signedJwt("https://team.cloudflareaccess.com")
        val decoded = mockk<Jwt>()
        every { cloudflareDecoder.decode(token) } returns decoded

        assertThat(decoder.decode(token)).isSameAs(decoded)
    }

    @Test
    fun `routes a token with the google issuer to the google decoder`() {
        val token = signedJwt("https://accounts.google.com")
        val decoded = mockk<Jwt>()
        every { googleDecoder.decode(token) } returns decoded

        assertThat(decoder.decode(token)).isSameAs(decoded)
    }

    @Test
    fun `routes the scheme-less google issuer form too`() {
        val token = signedJwt("accounts.google.com")
        val decoded = mockk<Jwt>()
        every { googleDecoder.decode(token) } returns decoded

        assertThat(decoder.decode(token)).isSameAs(decoded)
    }

    @Test
    fun `rejects a token with an unrecognized issuer without calling either decoder`() {
        val token = signedJwt("https://evil.example.com")

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
        verify(exactly = 0) { cloudflareDecoder.decode(any()) }
        verify(exactly = 0) { googleDecoder.decode(any()) }
    }

    @Test
    fun `rejects a malformed token as refused, not as unauthenticated`() {
        assertThatThrownBy { decoder.decode("not-a-jwt") }.isInstanceOf(BadJwtException::class.java)
    }

    @Test
    fun `rejects an encrypted token without calling either decoder`() {
        val claims = JWTClaimsSet.Builder().issuer("https://accounts.google.com").build()
        val token =
            EncryptedJWT(JWEHeader(JWEAlgorithm.RSA_OAEP_256, EncryptionMethod.A256GCM), claims)
                .apply { encrypt(RSAEncrypter(key.toRSAPublicKey())) }
                .serialize()

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
        verify(exactly = 0) { googleDecoder.decode(any()) }
    }

    @Test
    fun `rejects an unsigned token without calling either decoder`() {
        val token = PlainJWT(JWTClaimsSet.Builder().issuer("https://accounts.google.com").build()).serialize()

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
        verify(exactly = 0) { googleDecoder.decode(any()) }
    }

    private fun signedJwt(issuer: String): String =
        SignedJWT(JWSHeader(JWSAlgorithm.RS256), JWTClaimsSet.Builder().issuer(issuer).build())
            .apply { sign(RSASSASigner(key)) }
            .serialize()

    private companion object {
        val key: RSAKey = RSAKeyGenerator(2048).generate()
    }
}
