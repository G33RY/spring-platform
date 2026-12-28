package hu.gergoimre.platform.security.edge

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.time.Clock
import java.time.Duration
import java.util.Date

private val DEFAULT_TTL: Duration = Duration.ofHours(1)

/**
 * Mints real, signed JWTs for local development and manual testing. The local edge is
 * not a bypass — it is the same seam ([ClaimsPrincipalConverter], the same
 * [org.springframework.security.oauth2.server.resource.web.BearerTokenResolver] shape,
 * the same filter chain) exercised with the local edge's own in-memory key instead of a
 * real identity provider. Every line downstream of the decoder runs identically to
 * production.
 */
class LocalTokenMinter(
    private val signingKey: RSAKey,
    private val clock: Clock,
    private val issuer: String,
    private val audience: String,
) {
    /**
     * Mints a token for a human caller — `sub` and `email` both set to [email],
     * matching the human branch of [CloudflareAccessPrincipalConverter].
     */
    fun mintForHuman(
        email: String,
        ttl: Duration = DEFAULT_TTL,
    ): String = mint(subject = email, extraClaims = mapOf("email" to email), ttl = ttl)

    /**
     * Mints a token for a service caller — empty `sub`, `common_name` set to
     * [clientId], matching a Cloudflare Access service token.
     */
    fun mintForService(
        clientId: String,
        ttl: Duration = DEFAULT_TTL,
    ): String = mint(subject = "", extraClaims = mapOf("common_name" to clientId), ttl = ttl)

    private fun mint(
        subject: String,
        extraClaims: Map<String, Any>,
        ttl: Duration,
    ): String {
        val now = clock.instant()
        val claimsBuilder =
            JWTClaimsSet
                .Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(ttl)))
        extraClaims.forEach { (key, value) -> claimsBuilder.claim(key, value) }

        val header = JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.keyID).build()
        val signedJwt = SignedJWT(header, claimsBuilder.build())
        signedJwt.sign(RSASSASigner(signingKey))
        return signedJwt.serialize()
    }
}
