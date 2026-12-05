package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/**
 * 관리자 화면 주소와 관리자 세션 설정을 바인딩한다.
 *
 * @property googleRedirectUri 관리자 화면 주소 아래의 Google 콜백 주소(예: https://admin.example.com/api/v1/admin/auth/google/callback).
 * 관리자 화면 주소를 이 값에서 뽑는다. Google 로그인을 켤 때는 Google Console에 등록한 값과 같아야 한다.
 * null이면 관리자 화면 주소가 없어 쿠키로 하는 변경 요청과 관리자 API CORS를 모두 막으며, 서버는 그대로 기동한다.
 * @property sessionValidity 로그인 시각부터 관리자 세션을 쓸 수 있는 절대 기간. 요청이 와도 늘어나지 않는다.
 */
@ConfigurationProperties(prefix = "mate.auth.admin")
class AdminAuthProperties(
    val googleRedirectUri: URI? = null,
    val sessionValidity: Duration = Duration.ofHours(12),
) {
    /**
     * 관리자 화면 주소(scheme://host[:port]). 콜백 주소에서 뽑으므로 따로 설정하지 않는다.
     * 쿠키로 인증한 변경 요청의 Origin 비교와 관리자 API CORS 허용 주소로 쓴다. 콜백 주소가 없으면 null이다.
     */
    val adminOrigin: String? =
        googleRedirectUri?.let { uri ->
            val port = if (uri.port == -1) "" else ":${uri.port}"
            "${uri.scheme}://${uri.host}$port"
        }

    init {
        googleRedirectUri?.let { uri ->
            val isLocalHttp = uri.scheme == "http" && (uri.host == "localhost" || uri.host == "127.0.0.1")
            require(uri.isAbsolute && (uri.scheme == "https" || isLocalHttp) && !uri.host.isNullOrBlank()) {
                "관리자 Google 콜백 주소는 HTTPS URI여야 합니다. 로컬 개발만 http://localhost를 허용합니다."
            }
            require(uri.userInfo == null && uri.query == null && uri.fragment == null) {
                "관리자 Google 콜백 주소에는 user info, query, fragment를 둘 수 없습니다."
            }
        }
        require(sessionValidity in Duration.ofHours(1)..Duration.ofHours(24)) { "관리자 세션 수명은 1시간 이상 24시간 이하여야 합니다." }
    }
}
