package hu.gergoimre.platform.security.edge

import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtTimestampValidator
import org.springframework.security.oauth2.jwt.JwtValidators
import java.time.Clock

/**
 * Spring Security's default JWT checks plus [checks], with expiry (`exp`/`nbf`) judged by
 * the injected [clock] instead of the system clock - the same clock that stamps every
 * other timestamp, including [LocalTokenMinter]'s tokens. `createDefaultWithValidators`
 * adds its own system-clock `JwtTimestampValidator` only when none is supplied, so every
 * other default check is kept.
 */
internal fun edgeTokenValidator(
    clock: Clock,
    vararg checks: OAuth2TokenValidator<Jwt>,
): OAuth2TokenValidator<Jwt> {
    val expiry = JwtTimestampValidator().apply { setClock(clock) }
    return JwtValidators.createDefaultWithValidators(listOf(expiry) + checks)
}
