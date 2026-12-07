package kr.co.mate.mate_api.global.config.properties

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI
import java.time.Duration

/**
 * 관리자 화면 주소와 관리자 세션 설정을 바인딩한다.
 *
 * @property adminOrigin 관리자 화면 주소(예: https://admin.example.com). 경로·user info·query·fragment 없이 scheme과 host[:port]만 쓴다.
 * null이면 관리자 화면 주소가 없어 쿠키로 하는 변경 요청과 관리자 API CORS를 모두 막으며, 서버는 그대로 기동한다.
 * @property sessionValidity 로그인 시각부터 관리자 세션을 쓸 수 있는 절대 기간. 요청이 와도 늘어나지 않는다.
 * @property maxFailedAttempts 한 계정에서 연속으로 이만큼 틀리면 잠근다.
 * @property lockDuration 계정을 잠그는 시간. 최고 관리자가 임시 비밀번호를 발급하면 바로 풀린다.
 * @property ipFailureLimit 한 IP에서 [ipFailureWindow] 동안 이만큼 틀리면 그 IP의 로그인을 잠시 막는다(429).
 * @property ipFailureWindow IP별 실패를 세는 기간.
 */
@ConfigurationProperties(prefix = "mate.auth.admin")
class AdminAuthProperties(
    adminOrigin: URI? = null,
    val sessionValidity: Duration = Duration.ofHours(12),
    val maxFailedAttempts: Int = 5,
    val lockDuration: Duration = Duration.ofMinutes(15),
    val ipFailureLimit: Int = 20,
    val ipFailureWindow: Duration = Duration.ofMinutes(15),
) {
    /**
     * 비교용 관리자 화면 주소(scheme://host[:port]). 설정 값의 끝 `/`는 뺀다.
     * 쿠키로 인증한 변경 요청의 Origin 비교와 관리자 API CORS 허용 주소로 쓴다. 설정이 없으면 null이다.
     */
    val adminOrigin: String? =
        adminOrigin?.let { uri ->
            val isLocalHttp = uri.scheme == "http" && (uri.host == "localhost" || uri.host == "127.0.0.1")
            require(uri.isAbsolute && (uri.scheme == "https" || isLocalHttp) && !uri.host.isNullOrBlank()) {
                "관리자 화면 주소는 HTTPS URI여야 합니다. 로컬 개발만 http://localhost를 허용합니다."
            }
            require(uri.rawPath.isNullOrEmpty() || uri.rawPath == "/") { "관리자 화면 주소에는 경로를 둘 수 없습니다." }
            require(uri.userInfo == null && uri.query == null && uri.fragment == null) {
                "관리자 화면 주소에는 user info, query, fragment를 둘 수 없습니다."
            }
            val port = if (uri.port == -1) "" else ":${uri.port}"
            "${uri.scheme}://${uri.host}$port"
        }

    init {
        require(sessionValidity in Duration.ofHours(1)..Duration.ofHours(24)) { "관리자 세션 수명은 1시간 이상 24시간 이하여야 합니다." }
        require(maxFailedAttempts > 0 && ipFailureLimit > 0) { "관리자 로그인 실패 한도는 1 이상이어야 합니다." }
        require(lockDuration > Duration.ZERO && ipFailureWindow > Duration.ZERO) { "관리자 로그인 잠금·제한 기간은 0보다 커야 합니다." }
    }
}
