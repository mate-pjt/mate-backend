package kr.co.mate.mate_api.global.security

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.util.UrlPathHelper

/**
 * 관리자 API 경로 판단을 한곳에서 한다. 내부 토큰 filter와 관리자 세션 filter가 이것만 쓴다.
 *
 * 컨트롤러 매칭과 같은 기준(퍼센트 인코딩과 세미콜론 덧붙임을 푼 경로)으로 본다. 그래야 `%61dmin-accounts`처럼
 * filter에서는 다른 경로로 보이고 컨트롤러에서는 같은 경로로 보이는 틈이 생기지 않는다.
 */
object AdminApiPath {
    private const val ADMIN_API_PREFIX = "/api/v1/admin/"
    private const val ADMIN_AUTH_PREFIX = "/api/v1/admin/auth/"
    private const val ADMIN_ACCOUNT_PATH = "/api/v1/admin/admin-accounts"

    /** 디코딩·정규화한 요청 경로. */
    fun of(request: HttpServletRequest): String = UrlPathHelper.defaultInstance.getPathWithinApplication(request)

    /** 관리자 API(/api/v1/admin/ 아래)인지. */
    fun isAdminApi(path: String): Boolean = path.startsWith(ADMIN_API_PREFIX)

    /** 관리자 로그인·로그아웃 경로(/api/v1/admin/auth/ 아래)인지. 세션 없이도 들어올 수 있는 경로다. */
    fun isAdminAuth(path: String): Boolean = path.startsWith(ADMIN_AUTH_PREFIX)

    /** 관리자 계정 관리 경로인지. 비슷한 이름(admin-accounts-report)은 포함하지 않는다. */
    fun isAdminAccount(path: String): Boolean = path == ADMIN_ACCOUNT_PATH || path.startsWith("$ADMIN_ACCOUNT_PATH/")
}
