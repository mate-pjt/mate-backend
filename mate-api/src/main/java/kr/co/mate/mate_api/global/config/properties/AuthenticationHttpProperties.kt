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
    val allowedFrontendOrigins: List<String>,
) {
    init {
        require(allowedFrontendOrigins.isNotEmpty()) {
            "허용 프론트 목록은 비어 있을 수 없습니다."
        }

        require(
            allowedFrontendOrigins.distinct().size ==
                allowedFrontendOrigins.size,
        ) {
            "허용 프론트 목록에 중복 주소를 둘 수 없습니다."
        }

        require(frontendOrigin in allowedFrontendOrigins) {
            "기본 복귀 주소는 허용 프론트 목록에 포함되어야 합니다."
        }

        allowedFrontendOrigins.forEach { origin ->
            validateOrigin(origin)
        }

        require(!forwardedHeadersEnabled || trustedProxyCidrs.isNotBlank()) {
            "Forwarded header를 활성화한 환경에는 신뢰할 load balancer CIDR이 필요합니다."
        }
    }

    /** 프론트 주소가 경로 없는 HTTP origin인지 검사하며 잘못된 설정은 거부한다. */
    private fun validateOrigin(value: String) {
        require(value.isNotBlank() && value.length <= 2048) {
            "프론트 origin은 비어 있지 않은 2048자 이하의 주소여야 합니다."
        }

        require('*' !in value && value.none(Char::isISOControl)) {
            "프론트 origin에는 wildcard나 제어문자를 둘 수 없습니다."
        }

        val uri =
            runCatching { URI(value) }
                .getOrElse {
                    throw IllegalArgumentException(
                        "프론트 origin은 올바른 URI여야 합니다.",
                    )
                }

        require(uri.scheme == "http" || uri.scheme == "https") {
            "프론트 origin scheme은 http 또는 https여야 합니다."
        }

        require(!uri.host.isNullOrBlank()) {
            "프론트 origin host는 필수입니다."
        }

        require(
            uri.userInfo == null &&
                uri.path.isEmpty() &&
                uri.query == null &&
                uri.fragment == null,
        ) {
            "프론트 origin에는 사용자 정보, 경로, query, fragment를 둘 수 없습니다."
        }

        require(
            (uri.port == -1 || uri.port in 1..65535) &&
                uri.rawAuthority?.endsWith(":") != true,
        ) {
            "프론트 origin의 port가 올바르지 않습니다."
        }
    }

    /** 보안 설정 출력에는 허용 origin만 표시하고 cookie 설정을 간결하게 유지한다. */
    override fun toString(): String =
        "AuthenticationHttpProperties(" +
            "frontendOrigin=$frontendOrigin, refreshCookieSecure=$refreshCookieSecure, " +
            "refreshOriginRequired=$refreshOriginRequired, forwardedHeadersEnabled=$forwardedHeadersEnabled)"
}
