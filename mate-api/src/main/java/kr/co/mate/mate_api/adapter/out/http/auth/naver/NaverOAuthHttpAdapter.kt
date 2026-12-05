package kr.co.mate.mate_api.adapter.out.http.auth.naver

import com.fasterxml.jackson.annotation.JsonProperty
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.NaverOAuthPort
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.domain.common.vo.Email
import kr.co.mate.mate_api.global.config.properties.NaverOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.JwtValidators
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.client.RestOperations
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.time.Clock

/** 공식 OIDC endpoint에서 code를 교환하고, 같은 응답의 access token으로 가입에 쓸 이메일·프로필을 한 번 읽는다. 토큰은 저장하지 않는다. */
@Component
@ConditionalOnProperty(prefix = "mate.auth.naver", name = ["enabled"], havingValue = "true")
class NaverOAuthHttpAdapter(
    private val properties: NaverOAuthProperties,
    @param:Qualifier("googleOAuthRestClient") private val http: RestClient,
    @Qualifier("googleOAuthJwkRestOperations") jwkHttp: RestOperations,
    private val secrets: OAuthSecretPort,
    private val clock: Clock,
) : NaverOAuthPort {
    // HTTP timeout만 공유하며 검증기·키 캐시·issuer·audience는 제공자별로 격리한다.
    private val decoder =
        NimbusJwtDecoder
            .withJwkSetUri("$ISSUER/oauth2/jwks")
            .jwsAlgorithm(SignatureAlgorithm.RS256)
            .restOperations(jwkHttp)
            .build()
            .also { it.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER)) }

    override fun buildAuthorizationUri(command: GoogleAuthorizationUriCommand): URI =
        UriComponentsBuilder
            .fromUriString("$ISSUER/oauth2/authorize")
            .queryParam("client_id", properties.clientId)
            .queryParam("redirect_uri", properties.redirectUri.toString())
            .queryParam("response_type", "code")
            .queryParam("scope", "openid")
            .queryParam("state", command.state)
            .queryParam("nonce", command.nonce)
            .queryParam("code_challenge", command.pkceChallenge)
            .queryParam("code_challenge_method", "S256")
            .build()
            .encode()
            .toUri()

    override fun exchangeAndVerify(command: GoogleCodeExchangeCommand): GoogleOAuthIdentity {
        val form =
            LinkedMultiValueMap<String, String>().apply {
                add("grant_type", "authorization_code")
                add("client_id", properties.clientId)
                add("client_secret", properties.clientSecret)
                add("redirect_uri", properties.redirectUri.toString())
                add("code", command.code)
                add("code_verifier", command.pkceVerifier)
            }
        val response =
            try {
                http
                    .post()
                    .uri("$ISSUER/oauth2/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenReply::class.java)
            } catch (exception: RestClientResponseException) {
                if (exception.statusCode.is4xxClientError && exception.statusCode.value() != 429) {
                    throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
                }
                throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
            } catch (exception: RestClientException) {
                throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
            }
        if (response?.error != null) throw MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        val token = response?.idToken?.takeIf(String::isNotBlank) ?: throw invalid()
        val jwt =
            try {
                decoder.decode(token)
            } catch (exception: JwtException) {
                throw invalid()
            }
        val nonce = jwt.claims["nonce"] as? String ?: throw invalid()
        val digest = runCatching { secrets.digestNonce(nonce) }.getOrElse { throw invalid() }
        if (jwt.expiresAt?.isAfter(clock.instant()) != true ||
            jwt.issuedAt == null ||
            jwt.audience != listOf(properties.clientId) ||
            jwt.claims["azp"]?.let { it != properties.clientId } == true ||
            !secrets.matchesDigest(digest, command.expectedNonceDigest)
        ) {
            throw invalid()
        }
        val subject = SocialSubject.of(jwt.claims["sub"] as? String ?: throw invalid())
        val accessToken = response?.accessToken?.takeIf(String::isNotBlank) ?: throw invalid()
        val profile = fetchProfile(accessToken)
        // 이메일은 네이버가 계정에 연결해 제공한 값이다. 사용자가 제공에 동의하지 않으면 null이며 가입은 거절된다.
        return GoogleOAuthIdentity(
            subject = subject,
            verifiedEmail = profile?.email?.let { runCatching { Email.of(it) }.getOrNull() },
            suggestedName = profile?.name?.trim()?.takeIf(String::isNotEmpty),
            profileImageUrl = profile?.profileImage?.trim()?.takeIf(String::isNotEmpty),
        )
    }

    /** 프로필 API는 사용자가 동의한 항목만 돌려준다. 동의하지 않은 항목은 응답에 없다. */
    private fun fetchProfile(accessToken: String): ProfileBody? {
        val reply =
            try {
                http
                    .get()
                    .uri(PROFILE_URI)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $accessToken")
                    .retrieve()
                    .body(ProfileReply::class.java)
            } catch (exception: RestClientException) {
                throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
            }
        if (reply?.resultcode != "00") throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
        return reply?.response
    }

    private fun invalid() = MateException(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)

    private class TokenReply(
        @param:JsonProperty("id_token") val idToken: String?,
        @param:JsonProperty("access_token") val accessToken: String?,
        val error: String?,
    )

    private class ProfileReply(
        val resultcode: String?,
        val response: ProfileBody?,
    )

    private class ProfileBody(
        val email: String?,
        val name: String?,
        @param:JsonProperty("profile_image") val profileImage: String?,
    )

    private companion object {
        const val ISSUER = "https://nid.naver.com"
        const val PROFILE_URI = "https://openapi.naver.com/v1/nid/me"
    }
}
