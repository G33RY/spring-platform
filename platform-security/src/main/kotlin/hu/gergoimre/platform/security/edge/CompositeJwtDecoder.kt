package hu.gergoimre.platform.security.edge

import com.nimbusds.jwt.JWTParser
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import java.text.ParseException

/**
 * Routes to the matching per-issuer [JwtDecoder] by the token's UNVERIFIED `iss` claim -
 * a routing hint only. The selected decoder still performs full signature, issuer,
 * audience and expiry verification, so a forged issuer cannot pick a decoder that would
 * otherwise accept the token; it can only pick a decoder that then rejects it.
 */
internal class CompositeJwtDecoder(
    private val decodersByIssuer: Map<String, JwtDecoder>,
) : JwtDecoder {
    override fun decode(token: String): Jwt {
        val issuer =
            try {
                JWTParser.parse(token).jwtClaimsSet.issuer
            } catch (ex: ParseException) {
                throw BadJwtException("Malformed token", ex)
            } ?: throw BadJwtException("Malformed token")
        val decoder = decodersByIssuer[issuer] ?: throw BadJwtException("Unrecognized issuer: $issuer")
        return decoder.decode(token)
    }
}
