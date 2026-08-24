package kr.co.mate.mate_api.adapter.out.http.auth.google

import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.cache.Cache
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.OAuth2TokenValidator
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.stereotype.Component
import org.springframework.web.client.RestOperations

/** Google 공식 JWKS의 RS256 key rotation과 OIDC claim·nonce 검증을 한 경계에서 수행한다. */
@Component
class GoogleIdTokenVerifier(
    properties: GoogleOAuthProperties,
    @Qualifier("googleOAuthJwkRestOperations") jwkRestOperations: RestOperations,
    @Qualifier("googleOAuthJwkCache") jwkCache: Cache,
    private val secrets: OAuthSecretPort,
) {
    private val decoder =
        NimbusJwtDecoder
            .withJwkSetUri(properties.jwkSetUri.toASCIIString())
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            .restOperations(jwkRestOperations)
            .cache(jwkCache)
            .build()
            .also { jwtDecoder ->
                jwtDecoder.setJwtValidator(
                    DelegatingOAuth2TokenValidator(
                        JwtValidators.createDefault(),
                        officialIssuerAndExpirationValidator(),
                        audienceAndAuthorizedPartyValidator(properties.clientId),
                    ),
                )
            }

    /** 서명·issuer·audience·만료·nonce를 검증하고 email과 무관한 subject identity를 반환한다. */
    fun verify(
        idToken: String,
        expectedNonceDigest: String,
    ): GoogleOAuthIdentity {
        val jwt =
            try {
                decoder.decode(idToken)
            } catch (exception: JwtException) {
                throw MateException(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
            }
        val nonce = jwt.getClaimAsString("nonce") ?: throw invalidToken()
        val actualNonceDigest = runCatching { secrets.digestNonce(nonce) }.getOrElse { throw invalidToken() }
        if (!secrets.matchesDigest(actualNonceDigest, expectedNonceDigest)) {
            throw invalidToken()
        }

        val subject = SocialSubject.of(jwt.subject ?: throw invalidToken())
        val verifiedEmail = verifiedEmail(jwt)
        return GoogleOAuthIdentity(
            subject = subject,
            verifiedEmail = verifiedEmail,
            suggestedName = jwt.getClaimAsString("name")?.trim()?.takeIf(String::isNotEmpty),
            profileImageUrl = jwt.getClaimAsString("picture")?.trim()?.takeIf(String::isNotEmpty),
        )
    }

    /** Google이 문서화한 두 issuer만 허용하고 OIDC 필수 expiration claim 존재를 강제한다. */
    private fun officialIssuerAndExpirationValidator(): OAuth2TokenValidator<Jwt> =
        OAuth2TokenValidator { jwt ->
            val issuerAllowed = jwt.getClaimAsString("iss") in OFFICIAL_ISSUERS
            if (issuerAllowed && jwt.expiresAt != null) {
                OAuth2TokenValidatorResult.success()
            } else {
                OAuth2TokenValidatorResult.failure(INVALID_ISSUER_OR_EXPIRATION_ERROR)
            }
        }

    /** audience가 client를 포함하고 azp가 있으면 audience 수와 무관하게 같은 client인지 검증한다. */
    private fun audienceAndAuthorizedPartyValidator(expectedClientId: String): OAuth2TokenValidator<Jwt> =
        OAuth2TokenValidator { jwt ->
            val audienceMatches = jwt.audience.contains(expectedClientId)
            val authorizedParty = jwt.getClaimAsString("azp")
            val authorizedPartyMatches =
                if (jwt.audience.size > 1) {
                    authorizedParty == expectedClientId
                } else {
                    authorizedParty == null || authorizedParty == expectedClientId
                }
            if (audienceMatches && authorizedPartyMatches) {
                OAuth2TokenValidatorResult.success()
            } else {
                OAuth2TokenValidatorResult.failure(INVALID_AUDIENCE_ERROR)
            }
        }

    /** verified claim이 명시적으로 true일 때만 가입 후보 이메일로 정규화한다. */
    private fun verifiedEmail(jwt: Jwt): Email? {
        if (jwt.claims["email_verified"] != true) {
            return null
        }
        val rawEmail = jwt.getClaimAsString("email") ?: return null
        return runCatching { Email.of(rawEmail) }.getOrNull()
    }

    /** 모든 ID token 검증 실패를 같은 외부 오류로 변환한다. */
    private fun invalidToken(): MateException = MateException(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)

    private companion object {
        val OFFICIAL_ISSUERS = setOf("https://accounts.google.com", "accounts.google.com")
        val INVALID_ISSUER_OR_EXPIRATION_ERROR =
            OAuth2Error("invalid_token", "Google ID token issuer 또는 expiration이 올바르지 않습니다.", null)
        val INVALID_AUDIENCE_ERROR = OAuth2Error("invalid_token", "Google ID token audience가 올바르지 않습니다.", null)
    }
}
