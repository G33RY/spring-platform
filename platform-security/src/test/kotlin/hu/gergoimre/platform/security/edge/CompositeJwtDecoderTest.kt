package hu.gergoimre.platform.security.edge

import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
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
        val token = plainJwt("https://team.cloudflareaccess.com")
        val decoded = mockk<Jwt>()
        every { cloudflareDecoder.decode(token) } returns decoded

        assertThat(decoder.decode(token)).isSameAs(decoded)
    }

    @Test
    fun `routes a token with the google issuer to the google decoder`() {
        val token = plainJwt("https://accounts.google.com")
        val decoded = mockk<Jwt>()
        every { googleDecoder.decode(token) } returns decoded

        assertThat(decoder.decode(token)).isSameAs(decoded)
    }

    @Test
    fun `routes the scheme-less google issuer form too`() {
        val token = plainJwt("accounts.google.com")
        val decoded = mockk<Jwt>()
        every { googleDecoder.decode(token) } returns decoded

        assertThat(decoder.decode(token)).isSameAs(decoded)
    }

    @Test
    fun `rejects a token with an unrecognized issuer without calling either decoder`() {
        val token = plainJwt("https://evil.example.com")

        assertThatThrownBy { decoder.decode(token) }.isInstanceOf(BadJwtException::class.java)
        verify(exactly = 0) { cloudflareDecoder.decode(any()) }
        verify(exactly = 0) { googleDecoder.decode(any()) }
    }

    @Test
    fun `rejects a malformed token as refused, not as unauthenticated`() {
        assertThatThrownBy { decoder.decode("not-a-jwt") }.isInstanceOf(BadJwtException::class.java)
    }

    private fun plainJwt(issuer: String): String = PlainJWT(JWTClaimsSet.Builder().issuer(issuer).build()).serialize()
}
