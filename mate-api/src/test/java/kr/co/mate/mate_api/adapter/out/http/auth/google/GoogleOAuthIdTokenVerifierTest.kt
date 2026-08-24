package kr.co.mate.mate_api.adapter.out.http.auth.google

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import kr.co.mate.mate_api.adapter.out.security.auth.oauth.JcaOAuthSecretAdapter
import kr.co.mate.mate_api.application.port.out.auth.oauth.OAuthSecretPort
import kr.co.mate.mate_api.global.config.properties.GoogleOAuthProperties
import kr.co.mate.mate_api.global.config.properties.OAuthSecurityProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.cache.concurrent.ConcurrentMapCache
import org.springframework.http.MediaType
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestTemplate
import java.net.URI
import java.security.SecureRandom
import java.time.Instant
import java.util.Date
import java.util.UUID

class GoogleOAuthIdTokenVerifierTest {
    private val secrets: OAuthSecretPort =
        JcaOAuthSecretAdapter(OAuthSecurityProperties(ENCRYPTION_KEY), SecureRandom())

    @Test
    fun `RS256 token accepts multiple audience only when azp matches and does not require verified email for identity`() {
        val key = rsaKey("kid-1")
        val fixture = verifier(key)
        val nonce = secrets.generateAuthorizationSecrets(UUID.randomUUID())
        val token =
            signedToken(
                key,
                nonce.nonce,
                audience = listOf(CLIENT_ID, "another-audience"),
                authorizedParty = CLIENT_ID,
                emailVerified = false,
            )

        val identity = fixture.verifier.verify(token, nonce.nonceDigest)

        assertThat(identity.subject.value).isEqualTo("google-subject")
        assertThat(identity.verifiedEmail).isNull()
        fixture.server.verify()
    }

    @Test
    fun `both documented Google issuer values are accepted`() {
        val key = rsaKey("kid-issuer")
        val fixture = verifier(key)
        val nonce = secrets.generateAuthorizationSecrets(UUID.randomUUID())

        listOf("https://accounts.google.com", "accounts.google.com").forEach { issuer ->
            val identity = fixture.verifier.verify(signedToken(key, nonce.nonce, issuer = issuer), nonce.nonceDigest)
            assertThat(identity.subject.value).isEqualTo("google-subject")
        }

        fixture.server.verify()
    }

    @Test
    fun `issuer audience expiry nonce and multiple audience azp failures are rejected with one stable error`() {
        val key = rsaKey("kid-1")
        val fixture = verifier(key)
        val nonce = secrets.generateAuthorizationSecrets(UUID.randomUUID())
        val invalidTokens =
            listOf(
                signedToken(key, nonce.nonce, issuer = "https://evil.example"),
                signedToken(key, nonce.nonce, expiresAt = null),
                signedToken(key, nonce.nonce, audience = listOf("other-client")),
                signedToken(key, nonce.nonce, expiresAt = Instant.now().minusSeconds(60)),
                signedToken(key, "X".repeat(43)),
                signedToken(
                    key,
                    nonce.nonce,
                    audience = listOf(CLIENT_ID, "another-audience"),
                    authorizedParty = "other-client",
                ),
                signedToken(key, nonce.nonce, authorizedParty = "other-client"),
                signedToken(key, nonce.nonce, audience = listOf(CLIENT_ID, "another-audience")),
            )

        invalidTokens.forEach { token ->
            assertThatThrownBy { fixture.verifier.verify(token, nonce.nonceDigest) }
                .isInstanceOfSatisfying(MateException::class.java) {
                    assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
                }
        }
    }

    @Test
    fun `non allowlisted HMAC algorithm is rejected before identity claims are trusted`() {
        val key = rsaKey("kid-1")
        val fixture = verifier(key)
        val nonce = secrets.generateAuthorizationSecrets(UUID.randomUUID())
        val claims = claims(nonce.nonce)
        val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims)
        jwt.sign(MACSigner(ByteArray(32) { 7 }))

        assertThatThrownBy { fixture.verifier.verify(jwt.serialize(), nonce.nonceDigest) }
            .isInstanceOfSatisfying(MateException::class.java) {
                assertThat(it.errorCode).isEqualTo(AuthenticationErrorCode.OAUTH_ID_TOKEN_INVALID)
            }
    }

    @Test
    fun `unknown kid refreshes cached official JWKS and verifies rotated Google key`() {
        val first = rsaKey("kid-1")
        val rotated = rsaKey("kid-2")
        val restTemplate = RestTemplate()
        val server = MockRestServiceServer.bindTo(restTemplate).build()
        server.expect(requestTo(JWK_SET_URI)).andRespond(withSuccess(JWKSet(first.toPublicJWK()).toString(), MediaType.APPLICATION_JSON))
        server.expect(requestTo(JWK_SET_URI)).andRespond(withSuccess(JWKSet(rotated.toPublicJWK()).toString(), MediaType.APPLICATION_JSON))
        val verifier = GoogleIdTokenVerifier(properties(), restTemplate, ConcurrentMapCache("rotating-google-jwks"), secrets)
        val nonce = secrets.generateAuthorizationSecrets(UUID.randomUUID())

        verifier.verify(signedToken(first, nonce.nonce), nonce.nonceDigest)
        verifier.verify(signedToken(rotated, nonce.nonce), nonce.nonceDigest)

        server.verify()
    }

    @Test
    fun `validator constants keep the exact Google issuer allowlist and stable invalid token code`() {
        val field = GoogleIdTokenVerifier::class.java.getDeclaredField("Companion").apply { trySetAccessible() }
        val companion = field.get(null)
        val issuers = companion.javaClass.getMethod("getOFFICIAL_ISSUERS").invoke(companion) as Set<*>
        val issuerError =
            companion.javaClass.getMethod("getINVALID_ISSUER_OR_EXPIRATION_ERROR").invoke(companion) as OAuth2Error
        val audienceError = companion.javaClass.getMethod("getINVALID_AUDIENCE_ERROR").invoke(companion) as OAuth2Error

        assertThat(issuers).containsExactlyInAnyOrder("https://accounts.google.com", "accounts.google.com")
        assertThat(issuerError.errorCode).isEqualTo("invalid_token")
        assertThat(audienceError.errorCode).isEqualTo("invalid_token")
    }

    private fun verifier(key: RSAKey): VerifierFixture {
        val restTemplate = RestTemplate()
        val server = MockRestServiceServer.bindTo(restTemplate).build()
        server.expect(requestTo(JWK_SET_URI)).andRespond(withSuccess(JWKSet(key.toPublicJWK()).toString(), MediaType.APPLICATION_JSON))
        return VerifierFixture(
            GoogleIdTokenVerifier(properties(), restTemplate, ConcurrentMapCache("google-jwks-${key.keyID}"), secrets),
            server,
        )
    }

    private fun signedToken(
        key: RSAKey,
        nonce: String,
        issuer: String = ISSUER,
        audience: List<String> = listOf(CLIENT_ID),
        authorizedParty: String? = null,
        expiresAt: Instant? = Instant.now().plusSeconds(300),
        emailVerified: Boolean = true,
    ): String {
        val claims = claims(nonce, issuer, audience, authorizedParty, expiresAt, emailVerified)
        val jwt =
            SignedJWT(
                JWSHeader
                    .Builder(JWSAlgorithm.RS256)
                    .keyID(key.keyID)
                    .type(JOSEObjectType.JWT)
                    .build(),
                claims,
            )
        jwt.sign(RSASSASigner(key.toPrivateKey()))
        return jwt.serialize()
    }

    private fun claims(
        nonce: String,
        issuer: String = ISSUER,
        audience: List<String> = listOf(CLIENT_ID),
        authorizedParty: String? = null,
        expiresAt: Instant? = Instant.now().plusSeconds(300),
        emailVerified: Boolean = true,
    ): JWTClaimsSet =
        JWTClaimsSet
            .Builder()
            .issuer(issuer)
            .audience(audience)
            .subject("google-subject")
            .issueTime(Date.from(Instant.now().minusSeconds(5)))
            .claim("nonce", nonce)
            .claim("email", "google-user@example.com")
            .claim("email_verified", emailVerified)
            .claim("name", "Google User")
            .apply { expiresAt?.let { expirationTime(Date.from(it)) } }
            .apply { authorizedParty?.let { claim("azp", it) } }
            .build()

    private fun properties() =
        GoogleOAuthProperties(
            clientId = CLIENT_ID,
            clientSecret = "test-secret",
            redirectUri = URI("http://localhost:8080/api/v1/auth/oauth/google/callback"),
            jwkSetUri = URI(JWK_SET_URI),
        )

    private fun rsaKey(keyId: String): RSAKey = RSAKeyGenerator(2048).keyID(keyId).generate()

    private data class VerifierFixture(
        val verifier: GoogleIdTokenVerifier,
        val server: MockRestServiceServer,
    )

    private companion object {
        const val CLIENT_ID = "google-client"
        const val ISSUER = "https://accounts.google.com"
        const val JWK_SET_URI = "https://www.googleapis.com/oauth2/v3/certs"
        const val ENCRYPTION_KEY = "QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8="
    }
}
