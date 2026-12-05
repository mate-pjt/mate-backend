package kr.co.mate.mate_api.adapter.out.http.auth.google

import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleOAuthIdentity
import kr.co.mate.mate_api.domain.auth.vo.SocialSubject
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import java.net.URI

class GoogleOAuthHttpAdapterTest {
    @Test
    fun `authorization URI contains the exact OIDC PKCE contract and no client secret`() {
        val uri =
            GoogleOAuthHttpAdapter(RestClient.create(), mock(GoogleIdTokenVerifier::class.java), properties())
                .buildAuthorizationUri(GoogleAuthorizationUriCommand("state-value", "nonce-value", "challenge-value"))

        assertThat(uri.scheme).isEqualTo("https")
        assertThat(uri.host).isEqualTo("accounts.google.com")
        assertThat(uri.query)
            .contains(
                "client_id=google-client",
                "response_type=code",
                "scope=openid profile email",
                "state=state-value",
                "nonce=nonce-value",
                "code_challenge=challenge-value",
                "code_challenge_method=S256",
                "redirect_uri=http://localhost:8080/api/v1/auth/oauth/google/callback",
            ).doesNotContain("google-secret")
    }

    @Test
    fun `successful token exchange delegates only the id token and expected nonce digest to verifier`() {
        val builder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(builder).build()
        server
            .expect(requestTo(TOKEN_URI))
            .andExpect(method(HttpMethod.POST))
            // 명령에 redirectUri가 없으면 사용자 로그인 콜백 설정값을 그대로 쓴다.
            .andExpect(content().formDataContains(mapOf("redirect_uri" to "http://localhost:8080/api/v1/auth/oauth/google/callback")))
            .andRespond(withSuccess("{\"id_token\":\"signed-id-token\"}", MediaType.APPLICATION_JSON))
        val verifier = mock(GoogleIdTokenVerifier::class.java)
        val expected = GoogleOAuthIdentity(SocialSubject.of("google-subject"), null, null, null)
        `when`(verifier.verify("signed-id-token", "nonce-digest")).thenReturn(expected)

        val result =
            GoogleOAuthHttpAdapter(builder.build(), verifier, properties())
                .exchangeAndVerify(GoogleCodeExchangeCommand("code", "P".repeat(43), "nonce-digest"))

        assertThat(result).isSameAs(expected)
        verify(verifier).verify("signed-id-token", "nonce-digest")
        server.verify()
    }

    @Test
    fun `admin redirect URI in the command replaces the user callback for both authorization and token exchange`() {
        val adminCallback = URI("https://admin.mate.example/api/v1/admin/auth/google/callback")
        val authorizationUri =
            GoogleOAuthHttpAdapter(RestClient.create(), mock(GoogleIdTokenVerifier::class.java), properties())
                .buildAuthorizationUri(GoogleAuthorizationUriCommand("state-value", "nonce-value", "challenge-value", adminCallback))
        assertThat(authorizationUri.query).contains("redirect_uri=$adminCallback")

        val builder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(builder).build()
        server
            .expect(requestTo(TOKEN_URI))
            .andExpect(content().formDataContains(mapOf("redirect_uri" to adminCallback.toString())))
            .andRespond(withSuccess("{\"id_token\":\"signed-id-token\"}", MediaType.APPLICATION_JSON))
        val verifier = mock(GoogleIdTokenVerifier::class.java)
        `when`(verifier.verify("signed-id-token", "nonce-digest")).thenReturn(GoogleOAuthIdentity(SocialSubject.of("s"), null, null, null))

        GoogleOAuthHttpAdapter(builder.build(), verifier, properties())
            .exchangeAndVerify(GoogleCodeExchangeCommand("code", "P".repeat(43), "nonce-digest", adminCallback))
        server.verify()
    }

    @Test
    fun `missing id token is rejected before verifier invocation`() {
        val builder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo(TOKEN_URI)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON))

        assertThatThrownBy {
            GoogleOAuthHttpAdapter(builder.build(), mock(GoogleIdTokenVerifier::class.java), properties())
                .exchangeAndVerify(GoogleCodeExchangeCommand("code", "P".repeat(43), "nonce-digest"))
        }.isInstanceOfSatisfying(MateException::class.java) { error ->
            assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
        }
        server.verify()
    }

    @Test
    fun `token endpoint rate limit and server errors are provider unavailable while invalid grants are request invalid`() {
        listOf(
            HttpStatus.BAD_REQUEST to AuthenticationErrorCode.OAUTH_REQUEST_INVALID,
            HttpStatus.UNAUTHORIZED to AuthenticationErrorCode.OAUTH_REQUEST_INVALID,
            HttpStatus.TOO_MANY_REQUESTS to AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE,
            HttpStatus.SERVICE_UNAVAILABLE to AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE,
        ).forEach { (status, expected) ->
            val builder = RestClient.builder()
            val server = MockRestServiceServer.bindTo(builder).build()
            server.expect(requestTo(TOKEN_URI)).andRespond(withStatus(status))

            assertThatThrownBy {
                GoogleOAuthHttpAdapter(builder.build(), mock(GoogleIdTokenVerifier::class.java), properties())
                    .exchangeAndVerify(GoogleCodeExchangeCommand("code", "P".repeat(43), "nonce-digest"))
            }.isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(expected)
            }
            server.verify()
        }
    }

    @Test
    fun `token endpoint timeout becomes stable provider unavailable error`() {
        val restClientBuilder = RestClient.builder()
        val server = MockRestServiceServer.bindTo(restClientBuilder).build()
        server
            .expect(requestTo(TOKEN_URI))
            .andExpect(method(HttpMethod.POST))
            .andRespond { throw ResourceAccessException("simulated timeout") }
        val adapter = GoogleOAuthHttpAdapter(restClientBuilder.build(), mock(GoogleIdTokenVerifier::class.java), properties())

        assertThatThrownBy {
            adapter.exchangeAndVerify(GoogleCodeExchangeCommand("code", "P".repeat(43), "nonce-digest"))
        }.isInstanceOfSatisfying(MateException::class.java) { error ->
            assertThat(error.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
        }
        server.verify()
    }

    private fun properties() =
        GoogleOAuthProperties(
            clientId = "google-client",
            clientSecret = "google-secret",
            redirectUri = URI("http://localhost:8080/api/v1/auth/oauth/google/callback"),
        )

    private companion object {
        const val TOKEN_URI = "https://oauth2.googleapis.com/token"
    }
}
