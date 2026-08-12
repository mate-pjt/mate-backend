package kr.co.mate.mate_api.adapter.out.security.auth

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenVerifyCommand
import kr.co.mate.mate_api.global.config.properties.JwtKeyProperties
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.Base64
import java.util.Date
import java.util.UUID

class NimbusAccessTokenVerifierAdapterTest {
    private val properties =
        JwtProperties(
            issuer = ISSUER,
            audience = AUDIENCE,
            accessTokenValidity = Duration.ofMinutes(30),
            currentKey = JwtKeyProperties(CURRENT_KID, CURRENT_KEY),
            previousKey = JwtKeyProperties(PREVIOUS_KID, PREVIOUS_KEY),
        )
    private val adapter = NimbusAccessTokenVerifierAdapter(properties)

    @Test
    fun `current and previous kid each select exactly their own valid key`() {
        val current = adapter.verify(command(token()))
        val previous = adapter.verify(command(token(kid = PREVIOUS_KID, signingKey = decode(PREVIOUS_KEY))))

        assertThat(current.accountId).isEqualTo(ACCOUNT_ID)
        assertThat(current.loginSessionId).isEqualTo(SESSION_ID)
        assertThat(current.accessTokenId).isEqualTo(TOKEN_ID)
        assertThat(previous).isEqualTo(current)
    }

    @Test
    fun `missing unknown or mismatched kid and non HS256 algorithm are rejected`() {
        assertInvalid(token(kid = null))
        assertInvalid(token(kid = "unknown-v9"))
        assertInvalid(token(signingKey = decode(OTHER_KEY)))
        assertInvalid(token(algorithm = JWSAlgorithm.HS384, signingKey = ByteArray(64) { (it + 1).toByte() }))
    }

    @Test
    fun `issuer single audience token type and positive subject are exact`() {
        assertInvalid(token(issuer = "other-api"))
        assertInvalid(token(audience = listOf(AUDIENCE, "other-client")))
        assertInvalid(token(audience = listOf("other-client")))
        assertInvalid(token(tokenType = "REFRESH"))
        assertInvalid(token(subject = "0"))
        assertInvalid(token(subject = "not-a-long"))
    }

    @Test
    fun `sid and jti require canonical UUID strings`() {
        assertInvalid(token(sessionId = "not-a-uuid"))
        assertInvalid(token(sessionId = SESSION_ID.toString().uppercase()))
        assertInvalid(token(tokenId = "not-a-uuid"))
        assertInvalid(token(tokenId = TOKEN_ID.toString().uppercase()))
    }

    @Test
    fun `iat may equal now but cannot be future and exp must be exclusive with exact thirty minute lifetime`() {
        adapter.verify(command(token(issuedAt = NOW, expiresAt = NOW.plusSeconds(1800))))

        assertInvalid(token(issuedAt = NOW.plusSeconds(1), expiresAt = NOW.plusSeconds(1801)))
        assertInvalid(token(issuedAt = NOW.minusSeconds(1800), expiresAt = NOW))
        assertInvalid(token(expiresAt = NOW.plusSeconds(1799)))
        assertInvalid(token(expiresAt = NOW.plusSeconds(1801)))
    }

    @Test
    fun `malformed JWT and verification command never expose the raw token`() {
        val malformed = "secret-jwt-value"

        assertThatThrownBy { adapter.verify(command(malformed)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
                assertThat(it.message).doesNotContain(malformed)
            }
        assertThat(command(malformed).toString()).doesNotContain(malformed)
    }

    private fun assertInvalid(rawToken: String) {
        assertThatThrownBy { adapter.verify(command(rawToken)) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)
                assertThat(it.message).doesNotContain(rawToken)
            }
    }

    private fun command(rawToken: String) = AccessTokenVerifyCommand(rawToken, NOW.atOffset(ZoneOffset.UTC))

    private fun token(
        algorithm: JWSAlgorithm = JWSAlgorithm.HS256,
        kid: String? = CURRENT_KID,
        signingKey: ByteArray = decode(CURRENT_KEY),
        issuer: String = ISSUER,
        audience: List<String> = listOf(AUDIENCE),
        subject: String = ACCOUNT_ID.toString(),
        sessionId: String = SESSION_ID.toString(),
        tokenId: String = TOKEN_ID.toString(),
        tokenType: String = "ACCESS",
        issuedAt: Instant = NOW.minusSeconds(60),
        expiresAt: Instant = issuedAt.plusSeconds(1800),
    ): String {
        val headerBuilder = JWSHeader.Builder(algorithm)
        kid?.let(headerBuilder::keyID)
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .claim("sid", sessionId)
                .jwtID(tokenId)
                .claim("tokenType", tokenType)
                .issueTime(Date.from(issuedAt))
                .expirationTime(Date.from(expiresAt))
                .build()
        return SignedJWT(headerBuilder.build(), claims).apply { sign(MACSigner(signingKey)) }.serialize()
    }

    private fun decode(value: String): ByteArray = Base64.getDecoder().decode(value)

    private companion object {
        const val ISSUER = "mate-api"
        const val AUDIENCE = "mate-web"
        const val CURRENT_KID = "current-v2"
        const val PREVIOUS_KID = "previous-v1"
        const val CURRENT_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8="
        const val PREVIOUS_KEY = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8="
        const val OTHER_KEY = "QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8="
        const val ACCOUNT_ID = 42L
        val SESSION_ID: UUID = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000042")
        val TOKEN_ID: UUID = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000043")
        val NOW: Instant = Instant.parse("2026-08-11T05:45:00Z")
    }
}
