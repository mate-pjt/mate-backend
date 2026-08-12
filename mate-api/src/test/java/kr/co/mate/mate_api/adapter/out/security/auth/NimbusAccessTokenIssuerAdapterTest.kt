package kr.co.mate.mate_api.adapter.out.security.auth

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.MACVerifier
import com.nimbusds.jwt.SignedJWT
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.global.config.properties.JwtKeyProperties
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID

class NimbusAccessTokenIssuerAdapterTest {
    @Test
    fun `issuer signs the final access JWT header claims and thirty minute expiry with current key only`() {
        val properties =
            JwtProperties(
                issuer = "mate-api",
                audience = "mate-web",
                accessTokenValidity = Duration.ofMinutes(30),
                currentKey = JwtKeyProperties("current-v2", CURRENT_KEY),
                previousKey = JwtKeyProperties("previous-v1", PREVIOUS_KEY),
            )
        val issuedAt = OffsetDateTime.of(2026, 8, 10, 12, 0, 0, 0, ZoneOffset.UTC)
        val sessionId = UUID.fromString("00000000-0000-0000-0000-000000000123")

        val token = NimbusAccessTokenIssuerAdapter(properties).issue(AccessTokenIssueCommand(42L, sessionId, issuedAt))
        val jwt = SignedJWT.parse(token.value)

        assertThat(jwt.header.algorithm).isEqualTo(JWSAlgorithm.HS256)
        assertThat(jwt.header.keyID).isEqualTo("current-v2")
        assertThat(jwt.verify(MACVerifier(Base64.getDecoder().decode(CURRENT_KEY)))).isTrue()
        assertThat(jwt.verify(MACVerifier(Base64.getDecoder().decode(PREVIOUS_KEY)))).isFalse()
        assertThat(jwt.jwtClaimsSet.issuer).isEqualTo("mate-api")
        assertThat(jwt.jwtClaimsSet.audience).containsExactly("mate-web")
        assertThat(jwt.jwtClaimsSet.subject).isEqualTo("42")
        assertThat(jwt.jwtClaimsSet.getStringClaim("sid")).isEqualTo(sessionId.toString())
        assertThat(jwt.jwtClaimsSet.getStringClaim("tokenType")).isEqualTo("ACCESS")
        assertThat(jwt.jwtClaimsSet.jwtid).isNotBlank()
        assertThat(jwt.jwtClaimsSet.issueTime.toInstant()).isEqualTo(issuedAt.toInstant())
        assertThat(jwt.jwtClaimsSet.expirationTime.toInstant()).isEqualTo(issuedAt.plusMinutes(30).toInstant())
        assertThat(token.expiresAt).isEqualTo(issuedAt.plusMinutes(30))
        assertThat(token.toString()).doesNotContain(token.value)
    }

    private companion object {
        const val CURRENT_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val PREVIOUS_KEY = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
    }
}
