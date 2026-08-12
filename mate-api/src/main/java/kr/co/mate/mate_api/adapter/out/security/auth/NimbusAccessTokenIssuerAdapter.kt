package kr.co.mate.mate_api.adapter.out.security.auth

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import kr.co.mate.mate_api.application.port.out.auth.AccessTokenIssuerPort
import kr.co.mate.mate_api.application.port.out.auth.command.AccessTokenIssueCommand
import kr.co.mate.mate_api.application.port.out.auth.result.IssuedAccessToken
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.springframework.stereotype.Component
import java.util.Date
import java.util.UUID

/** 현재 HS256 signing key로 최종 access JWT header와 claim 계약을 서명한다. */
@Component
class NimbusAccessTokenIssuerAdapter(
    private val properties: JwtProperties,
) : AccessTokenIssuerPort {
    /** current key만 사용해 iss·aud·sub·sid·jti·tokenType·iat·exp claim을 가진 JWT를 발급한다. */
    override fun issue(command: AccessTokenIssueCommand): IssuedAccessToken {
        require(command.accountId > 0L) { "Access JWT 계정 ID는 양수여야 합니다." }
        val expiresAt = command.issuedAt.plus(properties.accessTokenValidity)
        val key = properties.currentSigningKey()
        val header =
            JWSHeader
                .Builder(JWSAlgorithm.HS256)
                .type(JOSEObjectType.JWT)
                .keyID(key.id)
                .build()
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(properties.issuer)
                .audience(properties.audience)
                .subject(command.accountId.toString())
                .claim(SID_CLAIM, command.loginSessionId.toString())
                .jwtID(UUID.randomUUID().toString())
                .claim(TOKEN_TYPE_CLAIM, ACCESS_TOKEN_TYPE)
                .issueTime(Date.from(command.issuedAt.toInstant()))
                .expirationTime(Date.from(expiresAt.toInstant()))
                .build()
        val jwt = SignedJWT(header, claims)
        try {
            jwt.sign(MACSigner(key.key))
        } catch (exception: Exception) {
            // 서명 실패를 unchecked 예외로 바꿔 가입 트랜잭션의 Account·session·grant 변경을 함께 rollback한다.
            throw IllegalStateException("Access token issuance failed.", exception)
        }
        return IssuedAccessToken(jwt.serialize(), expiresAt)
    }

    private companion object {
        const val SID_CLAIM = "sid"
        const val TOKEN_TYPE_CLAIM = "tokenType"
        const val ACCESS_TOKEN_TYPE = "ACCESS"
    }
}
