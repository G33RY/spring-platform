package hu.gergoimre.platform.security.edge

import hu.gergoimre.platform.core.security.AppPrincipal
import org.springframework.security.oauth2.jwt.Jwt

/**
 * Everything Cloudflare-specific about CLAIMS is in this file; everything
 * Cloudflare-specific about TOKENS (the bearer header, the JWKS URI, issuer/audience
 * validation) is in [CloudflareAccessConfiguration]. Replacing Access with another
 * provider means writing a sibling of each and changing which edge is selected —
 * nothing downstream of [ClaimsPrincipalConverter] moves.
 */
class CloudflareAccessPrincipalConverter(
    directory: PrincipalDirectory,
) : ClaimsPrincipalConverter(directory) {
    override fun extractPrincipal(
        jwt: Jwt,
        directory: PrincipalDirectory,
    ): AppPrincipal? =
        when {
            // A person, authenticated by Access against the team's identity provider.
            // getClaimAsString() is nullable in the type system, but hasClaim() just
            // confirmed the claim is present.
            jwt.hasClaim(CLAIM_EMAIL) -> {
                directory.findHumanByEmail(requireNotNull(jwt.getClaimAsString(CLAIM_EMAIL)))
            }

            // An Access service token — machine-to-machine. Different claim shape: no
            // email, `sub` is the EMPTY STRING, and the client id arrives as
            // common_name (Cloudflare "Application token" reference).
            jwt.hasClaim(CLAIM_COMMON_NAME) -> {
                directory.findServiceClient(requireNotNull(jwt.getClaimAsString(CLAIM_COMMON_NAME)))
            }

            else -> {
                null
            }
        }

    private companion object {
        const val CLAIM_EMAIL = "email"
        const val CLAIM_COMMON_NAME = "common_name"
    }
}
