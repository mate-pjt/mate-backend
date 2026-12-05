package kr.co.mate.mate_api.adapter.out.http.auth.google

import com.fasterxml.jackson.annotation.JsonProperty
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthPort
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI

/** Google authorization URL과 token endpoint 호출을 조율하고 ID token 검증은 전용 verifier에 위임한다. */
@Component
class GoogleOAuthHttpAdapter(
    @param:Qualifier("googleOAuthRestClient")
    private val restClient: RestClient,
    private val verifier: GoogleIdTokenVerifier,
    private val properties: GoogleOAuthProperties,
) : GoogleOAuthPort {
    /** 고정 scope와 callback에 일회용 state·nonce·PKCE challenge를 포함한 URI를 만든다. 콜백은 명령에 있으면 그 값을 쓴다. */
    override fun buildAuthorizationUri(command: GoogleAuthorizationUriCommand): URI =
        UriComponentsBuilder
            .fromUri(properties.authorizationUri)
            .queryParam("client_id", properties.clientId)
            .queryParam("redirect_uri", (command.redirectUri ?: properties.redirectUri).toASCIIString())
            .queryParam("response_type", "code")
            .queryParam("scope", GOOGLE_SCOPES)
            .queryParam("state", command.state)
            .queryParam("nonce", command.nonce)
            .queryParam("code_challenge", command.pkceChallenge)
            .queryParam("code_challenge_method", "S256")
            .build()
            .encode()
            .toUri()

    /**
     * code를 한 번 교환하고 응답의 ID token만 verifier로 전달하며 Google token은 저장하지 않는다.
     * Google은 시작 때와 같은 redirect_uri를 요구하므로 명령의 콜백 주소를 시작 때와 같은 규칙으로 고른다.
     */
    override fun exchangeAndVerify(command: GoogleCodeExchangeCommand): GoogleOAuthIdentity {
        val body =
            LinkedMultiValueMap<String, String>().apply {
                add("code", command.code)
                add("client_id", properties.clientId)
                add("client_secret", properties.clientSecret)
                add("redirect_uri", (command.redirectUri ?: properties.redirectUri).toASCIIString())
                add("grant_type", "authorization_code")
                add("code_verifier", command.pkceVerifier)
            }
        val response =
            try {
                restClient
                    .post()
                    .uri(properties.tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(body)
                    .retrieve()
                    .body(GoogleTokenResponse::class.java)
            } catch (exception: RestClientResponseException) {
                throw providerResponseError(exception.statusCode)
            } catch (exception: ResourceAccessException) {
                throw MateException(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
            }
        val idToken =
            response?.idToken?.takeIf(String::isNotBlank)
                ?: throw MateException(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
        return verifier.verify(idToken, command.expectedNonceDigest)
    }

    /** 잘못되거나 재사용된 code는 요청 오류로, provider 장애는 재시도 가능한 오류로 구분한다. */
    private fun providerResponseError(status: HttpStatusCode): MateException =
        if (status.is4xxClientError && status.value() != 429) {
            MateException(AuthenticationErrorCode.OAUTH_REQUEST_INVALID)
        } else {
            MateException(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
        }

    /** Google token endpoint에서 필요한 ID token만 역직렬화한다. */
    private data class GoogleTokenResponse(
        @param:JsonProperty("id_token")
        val idToken: String?,
    )

    private companion object {
        const val GOOGLE_SCOPES = "openid profile email"
    }
}
