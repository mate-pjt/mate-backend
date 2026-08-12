package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI

/** 브라우저 인증 API의 exact CORS origin과 host-only refresh cookie 속성을 바인딩한다. */
@ConfigurationProperties(prefix = "mate.auth.http")
class AuthenticationHttpProperties(
    val frontendOrigin: String,
    val refreshCookieSecure: Boolean,
    val refreshOriginRequired: Boolean,
    val forwardedHeadersEnabled: Boolean = false,
    val trustedProxyCidrs: String = "",
) {
    init {
        val uri =
            runCatching { URI(frontendOrigin) }
                .getOrElse { throw IllegalArgumentException("Frontend origin은 올바른 URI여야 합니다.", it) }
        require(uri.scheme == "http" || uri.scheme == "https") { "Frontend origin scheme은 http 또는 https여야 합니다." }
        require(!uri.host.isNullOrBlank()) { "Frontend origin host는 필수입니다." }
        require(uri.userInfo == null && uri.path.isEmpty() && uri.query == null && uri.fragment == null) {
            "Frontend origin에는 user info, path, query, fragment를 둘 수 없습니다."
        }
        require(frontendOrigin != "*" && !frontendOrigin.contains('*')) { "Credentials CORS에 wildcard origin을 사용할 수 없습니다." }
        require(!forwardedHeadersEnabled || trustedProxyCidrs.isNotBlank()) {
            "Forwarded header를 활성화한 환경에는 신뢰할 load balancer CIDR이 필요합니다."
        }
    }

    /** 보안 설정 출력에는 허용 origin만 표시하고 cookie 설정을 간결하게 유지한다. */
    override fun toString(): String =
        "AuthenticationHttpProperties(" +
            "frontendOrigin=$frontendOrigin, refreshCookieSecure=$refreshCookieSecure, " +
            "refreshOriginRequired=$refreshOriginRequired, forwardedHeadersEnabled=$forwardedHeadersEnabled)"
}
