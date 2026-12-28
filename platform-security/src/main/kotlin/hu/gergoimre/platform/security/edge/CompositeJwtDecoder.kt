package hu.gergoimre.platform.security.edge

import com.nimbusds.jwt.JWTParser
import com.nimbusds.jwt.SignedJWT
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import java.text.ParseException

/**
 * Routes a signed token to the matching per-issuer [JwtDecoder] by its UNVERIFIED `iss` claim -
 * a routing hint only. The selected decoder still performs full signature, issuer,
 * audience and expiry verification, so a forged issuer cannot pick a decoder that would
 * otherwise accept the token; it can only pick a decoder that then rejects it.
 */
internal class CompositeJwtDecoder(
    private val decodersByIssuer: Map<String, JwtDecoder>,
) : JwtDecoder {
    override fun decode(token: String): Jwt {
        val parsed =
            try {
                JWTParser.parse(token)
            } catch (ex: ParseException) {
                throw BadJwtException("Malformed token", ex)
            }
        // Both edges issue signed tokens only. An encrypted token has no readable claims
        // to route on, and an unsigned one has nothing a decoder could verify.
        val signed = parsed as? SignedJWT ?: throw BadJwtException("Unsupported token type")
        val issuer =
            try {
                signed.jwtClaimsSet.issuer
            } catch (ex: ParseException) {
                throw BadJwtException("Malformed token", ex)
            } ?: throw BadJwtException("Malformed token")
        val decoder = decodersByIssuer[issuer] ?: throw BadJwtException("Unrecognized issuer: $issuer")
        return decoder.decode(token)
    }
}
