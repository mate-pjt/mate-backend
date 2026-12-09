package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI

/** 설정하지 않으면 Google만 사용한다. 네이버를 켜는 환경만 앱 자격 증명과 전용 콜백을 제공한다. */
@ConfigurationProperties("mate.auth.naver")
class NaverOAuthProperties(
    val enabled: Boolean = false,
    val clientId: String = "",
    val clientSecret: String = "",
    val redirectUri: URI? = null,
) {
    init {
        if (enabled) {
            require(clientId.isNotBlank() && clientSecret.isNotBlank()) { "네이버 OAuth client 설정이 필요합니다." }
            val uri = requireNotNull(redirectUri) { "네이버 OAuth callback 설정이 필요합니다." }
            val local = uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost")
            require(
                (local || uri.scheme == "https") &&
                    !uri.host.isNullOrBlank() &&
                    uri.userInfo == null &&
                    uri.rawQuery == null &&
                    uri.rawFragment == null &&
                    uri.rawPath == "/api/v1/auth/oauth/naver/callback",
            ) {
                "네이버 OAuth callback은 네이버 전용 HTTPS 주소여야 합니다."
            }
        }
    }
}
