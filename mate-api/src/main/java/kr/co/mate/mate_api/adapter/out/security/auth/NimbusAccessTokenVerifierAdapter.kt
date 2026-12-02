package kr.co.mate.mate_api.adapter.out.security.auth

import com.nimbusds.jose.JOSEException
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.MACVerifier
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenVerifierPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenVerifyCommand
import kr.co.mate.mate_api.application.port.out.auth.result.VerifiedAccessTokenClaims
import kr.co.mate.mate_api.global.config.properties.JwtKeyMaterial
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.stereotype.Component
import java.text.ParseException
import java.time.Duration
import java.util.UUID

/** JWT header의 kid로 검증 key 하나를 선택해 HS256 서명과 access claim 계약을 검증한다. */
@Component
class NimbusAccessTokenVerifierAdapter(
    private val properties: JwtProperties,
) : AccessTokenVerifierPort {
    /** 서명을 먼저 확인한 뒤 issuer·audience·식별자·무관용 시간 claim을 검증한다. */
    override fun verify(command: AccessTokenVerifyCommand): VerifiedAccessTokenClaims {
        val jwt = parse(command.accessToken)
        val key = selectKey(jwt)
        if (!verifySignature(jwt, key)) {
            throw invalidAccessToken()
        }

        val claims =
            try {
                jwt.jwtClaimsSet
            } catch (exception: ParseException) {
                throw invalidAccessToken()
            }
        if (claims.issuer != properties.issuer || claims.audience != listOf(properties.audience)) {
            throw invalidAccessToken()
        }
        val tokenType = claims.getStringClaimStrict(TOKEN_TYPE_CLAIM)
        if (tokenType != ACCESS_TOKEN_TYPE) {
            throw invalidAccessToken()
        }

        val accountId = claims.subject?.toLongOrNull()?.takeIf { it > 0L } ?: throw invalidAccessToken()
        val sessionId = claims.getStringClaimStrict(SID_CLAIM).toCanonicalUuid()
        val accessTokenId = claims.jwtid?.toCanonicalUuid() ?: throw invalidAccessToken()
        val issuedAt = claims.issueTime?.toInstant() ?: throw invalidAccessToken()
        val expiresAt = claims.expirationTime?.toInstant() ?: throw invalidAccessToken()
        val now = command.verifiedAt.toInstant()
        if (
            issuedAt.isAfter(now) ||
            !now.isBefore(expiresAt) ||
            Duration.between(issuedAt, expiresAt).compareTo(properties.accessTokenValidity) != 0
        ) {
            throw invalidAccessToken()
        }
        return VerifiedAccessTokenClaims(accountId, sessionId, accessTokenId)
    }

    /** 원문을 예외에 연결하지 않고 JWT 구조 오류를 인증 오류로 바꾼다. */
    private fun parse(rawToken: String): SignedJWT =
        try {
            SignedJWT.parse(rawToken)
        } catch (exception: ParseException) {
            throw invalidAccessToken()
        }

    /** alg와 kid를 먼저 검사하고 current 또는 previous 중 정확히 지정된 key만 반환한다. */
    private fun selectKey(jwt: SignedJWT): JwtKeyMaterial {
        if (jwt.header.algorithm != JWSAlgorithm.HS256) {
            throw invalidAccessToken()
        }
        val keyId = jwt.header.keyID?.takeIf(String::isNotBlank) ?: throw invalidAccessToken()
        val current = properties.currentSigningKey()
        val previous = properties.previousVerificationKey()
        return when (keyId) {
            current.id -> current
            previous?.id -> previous
            else -> throw invalidAccessToken()
        }
    }

    /** 선택된 단 하나의 key로 MAC을 검증하고 crypto 입력 오류만 false로 처리한다. */
    private fun verifySignature(
        jwt: SignedJWT,
        key: JwtKeyMaterial,
    ): Boolean =
        try {
            jwt.verify(MACVerifier(key.key))
        } catch (exception: JOSEException) {
            false
        }

    /** 문자열 claim의 타입·누락 오류를 JWT 원문 없는 인증 오류로 바꾼다. */
    private fun JWTClaimsSet.getStringClaimStrict(name: String): String {
        val value =
            try {
                getStringClaim(name)
            } catch (exception: ParseException) {
                throw invalidAccessToken()
            }
        return value?.takeIf(String::isNotBlank) ?: throw invalidAccessToken()
    }

    /** UUID claim은 축약형이나 대문자 변형 없이 canonical 문자열만 허용한다. */
    private fun String.toCanonicalUuid(): UUID {
        val parsed =
            try {
                UUID.fromString(this)
            } catch (exception: IllegalArgumentException) {
                throw invalidAccessToken()
            }
        if (parsed.toString() != this) {
            throw invalidAccessToken()
        }
        return parsed
    }

    private fun invalidAccessToken() = MateException(AuthenticationErrorCode.ACCESS_TOKEN_INVALID)

    private companion object {
        const val SID_CLAIM = "sid"
        const val TOKEN_TYPE_CLAIM = "tokenType"
        const val ACCESS_TOKEN_TYPE = "ACCESS"
    }
}
