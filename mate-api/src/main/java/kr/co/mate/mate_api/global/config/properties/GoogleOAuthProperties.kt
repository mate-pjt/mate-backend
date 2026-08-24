package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration
import java.util.Base64

/** Google OAuth endpoint, client credential, callback URI와 네트워크 제한을 바인딩한다. */
@ConfigurationProperties(prefix = "mate.auth.google")
class GoogleOAuthProperties(
    val clientId: String,
    val clientSecret: String,
    val redirectUri: URI,
    val authorizationUri: URI = URI("https://accounts.google.com/o/oauth2/v2/auth"),
    val tokenUri: URI = URI("https://oauth2.googleapis.com/token"),
    val jwkSetUri: URI = URI("https://www.googleapis.com/oauth2/v3/certs"),
    val authorizationValidity: Duration = Duration.ofMinutes(5),
    val connectTimeout: Duration = Duration.ofSeconds(3),
    val readTimeout: Duration = Duration.ofSeconds(10),
) {
    init {
        require(clientId.isNotBlank()) { "Google OAuth client ID는 필수입니다." }
        require(clientSecret.isNotBlank()) { "Google OAuth client secret은 필수입니다." }
        requireHttps("redirectUri", redirectUri, allowLocalHttp = true)
        requireHttps("authorizationUri", authorizationUri)
        requireHttps("tokenUri", tokenUri)
        requireHttps("jwkSetUri", jwkSetUri)
        require(authorizationUri == OFFICIAL_AUTHORIZATION_URI) { "Google OAuth authorization endpoint는 공식 URI여야 합니다." }
        require(tokenUri == OFFICIAL_TOKEN_URI) { "Google OAuth token endpoint는 공식 URI여야 합니다." }
        require(jwkSetUri == OFFICIAL_JWK_SET_URI) { "Google OAuth JWKS endpoint는 공식 URI여야 합니다." }
        require(authorizationValidity in Duration.ofMinutes(1)..Duration.ofMinutes(10)) {
            "Google OAuth 요청 수명은 1분 이상 10분 이하여야 합니다."
        }
        require(connectTimeout.isPositive && connectTimeout <= readTimeout) {
            "Google OAuth connect timeout은 양수이며 read timeout 이하여야 합니다."
        }
        require(readTimeout <= Duration.ofSeconds(30)) { "Google OAuth read timeout은 30초 이하여야 합니다." }
    }

    /** client secret은 숨기고 운영 진단에 필요한 공개 endpoint와 client ID만 표시한다. */
    override fun toString(): String =
        "GoogleOAuthProperties(clientId=$clientId, clientSecret=[REDACTED], redirectUri=$redirectUri, " +
            "authorizationUri=$authorizationUri, tokenUri=$tokenUri, jwkSetUri=$jwkSetUri)"

    /** OAuth endpoint와 callback URI가 전송 중 노출되지 않는 scheme인지 확인한다. */
    private fun requireHttps(
        name: String,
        uri: URI,
        allowLocalHttp: Boolean = false,
    ) {
        val isLocalHttp =
            allowLocalHttp && uri.scheme == "http" && (uri.host == "localhost" || uri.host == "127.0.0.1")
        require(uri.isAbsolute && (uri.scheme == "https" || isLocalHttp) && !uri.host.isNullOrBlank()) {
            "$name 값은 HTTPS URI여야 합니다."
        }
        require(uri.userInfo == null && uri.fragment == null) { "$name 값에는 user info와 fragment를 둘 수 없습니다." }
    }

    private companion object {
        val OFFICIAL_AUTHORIZATION_URI: URI = URI("https://accounts.google.com/o/oauth2/v2/auth")
        val OFFICIAL_TOKEN_URI: URI = URI("https://oauth2.googleapis.com/token")
        val OFFICIAL_JWK_SET_URI: URI = URI("https://www.googleapis.com/oauth2/v3/certs")
    }
}

/** callback 때만 복원할 PKCE verifier를 DB에 암호화하기 위한 runtime key를 바인딩한다. */
@ConfigurationProperties(prefix = "mate.auth.oauth-security")
class OAuthSecurityProperties(
    encryptionKey: String,
) {
    private val encryptionKeyBytes = decodeKey(encryptionKey)

    /** 내부 배열이 외부에서 바뀌지 않도록 AES-256 key 복사본을 반환한다. */
    fun key(): ByteArray = encryptionKeyBytes.clone()

    /** 암호 key 원문이 설정 출력에 포함되지 않게 한다. */
    override fun toString(): String = "OAuthSecurityProperties(encryptionKey=[REDACTED])"

    /** Base64 key를 해석해 AES-256에 필요한 정확한 길이를 확인한다. */
    private fun decodeKey(encoded: String): ByteArray {
        val decoded =
            runCatching { Base64.getDecoder().decode(encoded) }
                .getOrElse { throw IllegalArgumentException("OAuth encryption key는 올바른 Base64여야 합니다.", it) }
        require(decoded.size == AES_256_KEY_BYTES) { "OAuth encryption key는 Base64 decode 후 32바이트여야 합니다." }
        return decoded
    }

    private companion object {
        const val AES_256_KEY_BYTES = 32
    }
}
