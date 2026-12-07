package kr.co.mate.mate_api.global.security

import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.security.core.AuthenticatedPrincipal
import java.time.Duration
import java.util.Collections

/**
 * 관리자 세션으로 인증한 운영자다. 역할은 이번 요청에서 저장소에서 새로 읽은 값이다.
 *
 * 인증 주체 이름은 "admin-account:<계정 ID>"이며, 관리자 계정 변경 이력 등 요청자 기록에 그대로 남는다.
 */
data class AdminPrincipal(
    val accountId: Long,
    val email: String,
    val role: AdminRole,
) : AuthenticatedPrincipal {
    override fun getName(): String = "admin-account:$accountId"
}

/**
 * 관리자 세션 쿠키의 이름·경로·속성을 한곳에 둔다.
 *
 * HttpOnly라 화면 스크립트가 읽을 수 없고, SameSite=Strict와 경로 /api/v1/admin으로 관리자 API 요청에만 실린다.
 */
object AdminSessionCookie {
    const val NAME = "mate_admin_session"
    const val PATH = "/api/v1/admin"

    /**
     * 새 세션 쿠키를 만든다.
     * @param value 세션 원문
     * @param maxAge 세션 만료까지 남은 시간
     * @param secure HTTPS에서만 보내게 할지. 로컬 개발만 false다.
     * @return 응답 Set-Cookie에 담을 쿠키
     */
    fun issue(
        value: String,
        maxAge: Duration,
        secure: Boolean,
    ): ResponseCookie = builder(value, secure).maxAge(maxAge).build()

    /**
     * 브라우저의 세션 쿠키를 지우는 쿠키를 만든다.
     * @param secure 발급 때와 같은 Secure 값
     * @return 같은 이름·경로에 Max-Age=0을 둔 쿠키
     */
    fun clear(secure: Boolean): ResponseCookie = builder("", secure).maxAge(Duration.ZERO).build()

    /**
     * 요청의 세션 쿠키 원문을 읽는다.
     * @param request 관리자 API 요청
     * @return 세션 쿠키가 정확히 하나일 때 그 값. 없거나 둘 이상이면 어느 것을 쓸지 정하지 않고 null
     */
    fun read(request: HttpServletRequest): String? =
        request.cookies
            .orEmpty()
            .filter { it.name == NAME }
            .singleOrNull()
            ?.value

    private fun builder(
        value: String,
        secure: Boolean,
    ): ResponseCookie.ResponseCookieBuilder =
        ResponseCookie
            .from(NAME, value)
            .httpOnly(true)
            .secure(secure)
            .sameSite("Strict")
            .path(PATH)

    /**
     * 쿠키로 인증하는 변경 요청이 관리자 화면에서 왔는지 확인한다. CSRF 토큰 대신 이 검사로 다른 사이트의 요청을 막는다.
     * @param request 변경 요청
     * @param adminOrigin 관리자 화면 주소. 설정 `mate.auth.admin.admin-origin`이 없으면 null이며 이때는 항상 false다.
     * @return Origin 헤더가 정확히 하나이고 관리자 화면 주소와 같으면 true
     */
    fun hasAdminOrigin(
        request: HttpServletRequest,
        adminOrigin: String?,
    ): Boolean {
        val origins = Collections.list(request.getHeaders(HttpHeaders.ORIGIN))
        return adminOrigin != null && origins.singleOrNull() == adminOrigin
    }
}
