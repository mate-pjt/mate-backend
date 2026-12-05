package kr.co.mate.mate_api.adapter.out.http.auth.naver

import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import kr.co.mate.mate_api.adapter.out.security.auth.oauth.JcaOAuthSecretAdapter
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleAuthorizationUriCommand
import kr.co.mate.mate_api.application.port.out.auth.oauth.GoogleCodeExchangeCommand
import kr.co.mate.mate_api.global.config.properties.NaverOAuthProperties
import kr.co.mate.mate_api.global.config.properties.OAuthSecurityProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestTemplate
import java.net.URI
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.util.Base64
import java.util.Date
import java.util.UUID

class NaverOAuthTransportTest {
    private val props =
        NaverOAuthProperties(true, "synthetic-client", "synthetic-secret", URI("https://mate.example/api/v1/auth/oauth/naver/callback"))
    private val builder = RestClient.builder()
    private val tokenServer = MockRestServiceServer.bindTo(builder).build()
    private val jwkHttp = RestTemplate()
    private val keys = MockRestServiceServer.bindTo(jwkHttp).build()
    private val secret =
        JcaOAuthSecretAdapter(OAuthSecurityProperties(Base64.getEncoder().encodeToString(ByteArray(32) { 13 })), SecureRandom())
    private val adapter = NaverOAuthHttpAdapter(props, builder.build(), jwkHttp, secret, Clock.systemUTC())
    private val attempt = secret.generateAuthorizationSecrets(UUID.randomUUID())
    private val cmd = GoogleCodeExchangeCommand("test-code", "A".repeat(43), attempt.nonceDigest)

    @Test
    fun `authorization uses only openid, state, nonce and S256 on official OIDC endpoint`() {
        val uri = adapter.buildAuthorizationUri(GoogleAuthorizationUriCommand("state", attempt.nonce, "challenge"))
        assertThat(uri.scheme).isEqualTo("https")
        assertThat(uri.host).isEqualTo("nid.naver.com")
        assertThat(uri.path).isEqualTo("/oauth2/authorize")
        assertThat(uri.query.split("&")).containsExactlyInAnyOrder(
            "client_id=synthetic-client",
            "response_type=code",
            "redirect_uri=" + props.redirectUri,
            "scope=openid",
            "state=state",
            "nonce=" + attempt.nonce,
            "code_challenge=challenge",
            "code_challenge_method=S256",
        )
    }

    @Test
    fun `서명된 subject와 프로필 API의 이메일을 함께 돌려주고 ID 토큰의 이메일 claim은 쓰지 않는다`() {
        providerReply()
        profileReply(
            """{"resultcode":"00","message":"success","response":{"id":"profile-id","email":"Member@Example.org","name":"네이버회원"}}""",
        )
        val identity = adapter.exchangeAndVerify(cmd)
        assertThat(identity.subject.value).isEqualTo("pairwise-id")
        assertThat(identity.verifiedEmail?.value).isEqualTo("member@example.org")
        assertThat(identity.suggestedName).isEqualTo("네이버회원")
        tokenServer.verify()
        keys.verify()
    }

    @Test
    fun `이메일 제공에 동의하지 않으면 이메일 없이 돌려준다`() {
        providerReply()
        profileReply("""{"resultcode":"00","message":"success","response":{"id":"profile-id"}}""")
        val identity = adapter.exchangeAndVerify(cmd)
        assertThat(identity.verifiedEmail).isNull()
        tokenServer.verify()
    }

    @Test
    fun `프로필 API가 실패하면 공급자 일시 오류로 끝낸다`() {
        providerReply()
        profileReply("""{"resultcode":"024","message":"Authentication failed"}""")
        assertThatThrownBy { adapter.exchangeAndVerify(cmd) }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_PROVIDER_UNAVAILABLE)
        }
    }

    @Test
    fun `wrong nonce rejected even if signed by provider`() {
        providerReply(nonce = "B".repeat(43))
        expectInvalid()
    }

    @Test
    fun `correct issuer cannot substitute another audience`() {
        providerReply(aud = "another-client")
        expectInvalid()
    }

    @Test
    fun `same client cannot substitute another issuer`() {
        providerReply(issuer = "https://accounts.google.com")
        expectInvalid()
    }

    @Test
    fun `expired signed token is rejected`() {
        providerReply(exp = Instant.now().minusSeconds(300))
        expectInvalid()
    }

    private fun expectInvalid() {
        assertThatThrownBy { adapter.exchangeAndVerify(cmd) }.isInstanceOfSatisfying(MateException::class.java) {
            assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
        }
        tokenServer.verify()
        keys.verify()
    }

    private fun providerReply(
        nonce: String = attempt.nonce,
        aud: String = props.clientId,
        issuer: String = "https://nid.naver.com",
        exp: Instant = Instant.now().plusSeconds(300),
    ) {
        val key = RSAKeyGenerator(2048).keyID("fake").generate()
        val claims =
            JWTClaimsSet
                .Builder()
                .issuer(issuer)
                .subject("pairwise-id")
                .audience(aud)
                .claim("azp", props.clientId)
                .claim("nonce", nonce)
                .claim("email_verified", true)
                .claim("email", "untrusted@example.org")
                .issueTime(Date.from(Instant.now().minusSeconds(301)))
                .expirationTime(Date.from(exp))
                .build()
        val signed = SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build(), claims)
        signed.sign(RSASSASigner(key.toPrivateKey()))
        keys
            .expect(requestTo("https://nid.naver.com/oauth2/jwks"))
            .andRespond(withSuccess(JWKSet(key.toPublicJWK()).toString(), MediaType.APPLICATION_JSON))
        val expected =
            LinkedMultiValueMap<String, String>().apply {
                add("grant_type", "authorization_code")
                add("client_id", props.clientId)
                add("client_secret", props.clientSecret)
                add("redirect_uri", props.redirectUri.toString())
                add("code", cmd.code)
                add("code_verifier", cmd.pkceVerifier)
            }
        tokenServer
            .expect(requestTo("https://nid.naver.com/oauth2/token"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().formData(expected))
            .andRespond(
                withSuccess("""{"id_token":"${signed.serialize()}","access_token":"synthetic-access"}""", MediaType.APPLICATION_JSON),
            )
    }

    private fun profileReply(body: String) {
        tokenServer
            .expect(requestTo("https://openapi.naver.com/v1/nid/me"))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-access"))
            .andRespond(withSuccess(body, MediaType.APPLICATION_JSON))
    }
}
