package kr.co.mate.mate_api.adapter.input.web.adminauth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.AdminPrincipal
import kr.co.mate.mate_api.global.security.AdminSessionCookie
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

/** 지금 로그인한 운영자다. role에 따라 관리자 계정 관리 화면을 보여 줄지 정한다. */
data class AdminMeResponse(
    val id: Long,
    val email: String,
    val role: AdminRole,
)

/** 로그아웃 결과다. 세션이 없었어도 항상 true다. */
data class AdminLogoutResponse(
    val loggedOut: Boolean,
)

/**
 * 관리자 세션의 현재 운영자 조회와 로그아웃을 HTTP로 연결한다.
 *
 * 세션 원문은 HttpOnly 쿠키로만 주고받아 화면 스크립트가 볼 수 없다.
 */
@Tag(name = "관리자 로그인", description = "관리자 세션의 현재 운영자를 확인하고 로그아웃합니다.")
@RestController
class AdminAuthController(
    private val sessions: AdminSessionUseCase,
    private val adminProperties: AdminAuthProperties,
    private val httpProperties: AuthenticationHttpProperties,
) {
    /**
     * 지금 세션의 운영자를 알려 준다. 내부 토큰 요청은 운영자가 아니므로 권한 단계에서 403이 된다.
     * @param authentication 관리자 세션으로 인증한 요청 정보
     * @return 계정 ID, 이메일, 이번 요청에서 읽은 역할
     */
    @Operation(summary = "현재 관리자", description = "관리자 세션 쿠키의 운영자 계정을 조회합니다.")
    @GetMapping("/api/v1/admin/me")
    fun me(authentication: Authentication): ResponseEntity<CommonResponse<AdminMeResponse>> {
        val principal = authentication.principal as? AdminPrincipal ?: throw MateException(GlobalErrorCode.FORBIDDEN)
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(AdminMeResponse(principal.accountId, principal.email, principal.role)))
    }

    /**
     * 관리자 세션을 끝내고 쿠키를 지운다. 세션이 없거나 이미 끝났어도 성공한다.
     * @param request 세션 쿠키와 Origin을 읽을 요청
     * @return loggedOut=true와 세션 쿠키 삭제
     * @throws MateException Origin이 관리자 화면 주소가 아니면 INVALID_REQUEST_ORIGIN(403)
     */
    @Operation(summary = "관리자 로그아웃")
    @PostMapping("/api/v1/admin/auth/logout")
    fun logout(request: HttpServletRequest): ResponseEntity<CommonResponse<AdminLogoutResponse>> {
        // 다른 사이트가 운영자를 몰래 로그아웃시키지 못하게 관리자 화면에서 온 요청만 받는다.
        if (!AdminSessionCookie.hasAdminOrigin(request, adminProperties.adminOrigin)) {
            throw MateException(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        }
        sessions.logout(AdminSessionCookie.read(request))
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE, AdminSessionCookie.clear(httpProperties.refreshCookieSecure).toString())
            .body(CommonResponse.success(AdminLogoutResponse(true)))
    }
}
