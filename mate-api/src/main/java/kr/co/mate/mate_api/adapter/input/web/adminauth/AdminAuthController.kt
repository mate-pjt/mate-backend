package kr.co.mate.mate_api.adapter.input.web.adminauth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.adapter.input.web.auth.ClientIpResolver
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginOutcome
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginUseCase
import kr.co.mate.mate_api.application.port.input.adminauth.AdminPasswordChangeOutcome
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.domain.adminaccount.AdminRole
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.AdminAuthProperties
import kr.co.mate.mate_api.global.config.properties.AuthenticationHttpProperties
import kr.co.mate.mate_api.global.exception.AdminAuthErrorCode
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.security.AdminPrincipal
import kr.co.mate.mate_api.global.security.AdminSessionCookie
import org.slf4j.MDC
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** 지금 로그인한 운영자다. role에 따라 관리자 계정 관리 화면을 보여 줄지 정한다. */
data class AdminMeResponse(
    val id: Long,
    val email: String,
    val role: AdminRole,
)

/** 관리자 로그인 요청이다. loginId는 관리자 계정 이메일이다. */
data class AdminLoginRequest(
    val loginId: String,
    val password: String,
) {
    /** 비밀번호가 로그에 남지 않게 한다. */
    override fun toString(): String = "AdminLoginRequest(loginId=[REDACTED], password=[REDACTED])"
}

/** 임시 비밀번호로 첫 로그인하면서 새 비밀번호를 정하는 요청이다. */
data class AdminInitialPasswordRequest(
    val loginId: String,
    val temporaryPassword: String,
    val newPassword: String,
) {
    /** 비밀번호가 로그에 남지 않게 한다. */
    override fun toString(): String =
        "AdminInitialPasswordRequest(loginId=[REDACTED], temporaryPassword=[REDACTED], newPassword=[REDACTED])"
}

/** 로그인한 관리자가 자기 비밀번호를 바꾸는 요청이다. */
data class AdminPasswordChangeRequest(
    val currentPassword: String,
    val newPassword: String,
) {
    /** 비밀번호가 로그에 남지 않게 한다. */
    override fun toString(): String = "AdminPasswordChangeRequest(currentPassword=[REDACTED], newPassword=[REDACTED])"
}

/** 비밀번호 변경 결과다. 성공하면 항상 true다. */
data class AdminPasswordChangeResponse(
    val changed: Boolean,
)

/** 로그아웃 결과다. 세션이 없었어도 항상 true다. */
data class AdminLogoutResponse(
    val loggedOut: Boolean,
)

/**
 * 관리자 아이디·비밀번호 로그인, 첫 비밀번호 설정, 현재 운영자 조회, 로그아웃을 HTTP로 연결한다.
 *
 * 세션 원문은 HttpOnly 쿠키로만 주고받아 화면 스크립트가 볼 수 없다.
 */
@Tag(name = "관리자 로그인", description = "관리자 아이디(이메일)·비밀번호로 로그인하고, 현재 운영자를 확인하고, 로그아웃합니다.")
@RestController
class AdminAuthController(
    private val sessions: AdminSessionUseCase,
    private val logins: AdminLoginUseCase,
    private val clientIps: ClientIpResolver,
    private val adminProperties: AdminAuthProperties,
    private val httpProperties: AuthenticationHttpProperties,
) {
    /**
     * 아이디(이메일)·비밀번호로 로그인하고 세션 쿠키를 심는다. 다른 사이트가 몰래 로그인시키지 못하게 관리자 화면 Origin만 받는다.
     * @param body 로그인 아이디와 비밀번호
     * @param request Origin과 요청 주소를 읽을 요청
     * @return 성공하면 계정 정보와 세션 쿠키, 실패하면 결과에 맞는 오류 응답
     * @throws MateException Origin이 관리자 화면 주소가 아니면 INVALID_REQUEST_ORIGIN(403)
     */
    @Operation(summary = "관리자 로그인", description = "관리자 아이디(이메일)와 비밀번호로 로그인합니다.")
    @PostMapping("/api/v1/admin/auth/login")
    fun login(
        @RequestBody body: AdminLoginRequest,
        request: HttpServletRequest,
    ): ResponseEntity<CommonResponse<AdminMeResponse>> {
        requireAdminOrigin(request)
        return respond(logins.login(body.loginId, body.password, clientIps.resolve(request)))
    }

    /**
     * 임시 비밀번호를 확인하고 새 비밀번호로 바꾼 뒤 바로 로그인한다. 관리자 화면 Origin만 받는다.
     * @param body 로그인 아이디, 임시 비밀번호, 새 비밀번호
     * @param request Origin과 요청 주소를 읽을 요청
     * @return 성공하면 계정 정보와 세션 쿠키, 실패하면 결과에 맞는 오류 응답
     * @throws MateException Origin이 관리자 화면 주소가 아니면 INVALID_REQUEST_ORIGIN(403)
     */
    @Operation(summary = "첫 비밀번호 설정", description = "임시 비밀번호로 확인한 뒤 새 비밀번호를 정하고 바로 로그인합니다.")
    @PostMapping("/api/v1/admin/auth/initial-password")
    fun completeInitialPassword(
        @RequestBody body: AdminInitialPasswordRequest,
        request: HttpServletRequest,
    ): ResponseEntity<CommonResponse<AdminMeResponse>> {
        requireAdminOrigin(request)
        val outcome = logins.completeInitialPassword(body.loginId, body.temporaryPassword, body.newPassword, clientIps.resolve(request))
        return respond(outcome)
    }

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
     * 로그인한 관리자가 지금 비밀번호를 확인하고 새 비밀번호로 바꾼다. 세션 인증과 관리자 화면 Origin은 세션 필터가 이미 확인했다.
     * 다른 기기의 세션은 모두 끝나고, 이 브라우저는 새 세션 쿠키로 이어서 쓴다.
     * @param body 지금 비밀번호와 새 비밀번호
     * @param authentication 관리자 세션으로 인증한 요청 정보
     * @return 성공하면 changed=true와 새 세션 쿠키, 실패하면 결과에 맞는 오류 응답
     */
    @Operation(summary = "내 비밀번호 변경", description = "지금 비밀번호를 확인한 뒤 새 비밀번호로 바꿉니다. 다른 기기의 로그인은 모두 끝납니다.")
    @PutMapping("/api/v1/admin/me/password")
    fun changePassword(
        @RequestBody body: AdminPasswordChangeRequest,
        authentication: Authentication,
    ): ResponseEntity<CommonResponse<AdminPasswordChangeResponse>> {
        val principal = authentication.principal as? AdminPrincipal ?: throw MateException(GlobalErrorCode.FORBIDDEN)
        return when (val outcome = logins.changePassword(principal.email, body.currentPassword, body.newPassword)) {
            is AdminPasswordChangeOutcome.Changed ->
                ResponseEntity
                    .ok()
                    .cacheControl(CacheControl.noStore())
                    .header(HttpHeaders.SET_COOKIE, sessionCookie(outcome.session.token))
                    .body(CommonResponse.success(AdminPasswordChangeResponse(true)))
            AdminPasswordChangeOutcome.CurrentPasswordMismatch -> fail(AdminAuthErrorCode.CURRENT_PASSWORD_MISMATCH)
            is AdminPasswordChangeOutcome.Locked ->
                fail(
                    AdminAuthErrorCode.LOGIN_RATE_LIMITED,
                    retryAfterSeconds = outcome.retryAfterSeconds,
                )
            is AdminPasswordChangeOutcome.PolicyViolation ->
                fail(
                    AdminAuthErrorCode.PASSWORD_POLICY_VIOLATION,
                    "${AdminAuthErrorCode.PASSWORD_POLICY_VIOLATION.message} ${outcome.rule.message}",
                )
        }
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
        requireAdminOrigin(request)
        sessions.logout(AdminSessionCookie.read(request))
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .header(HttpHeaders.SET_COOKIE, AdminSessionCookie.clear(httpProperties.refreshCookieSecure).toString())
            .body(CommonResponse.success(AdminLogoutResponse(true)))
    }

    private fun requireAdminOrigin(request: HttpServletRequest) {
        if (!AdminSessionCookie.hasAdminOrigin(request, adminProperties.adminOrigin)) {
            throw MateException(AuthenticationErrorCode.INVALID_REQUEST_ORIGIN)
        }
    }

    /** 로그인 결과를 응답으로 바꾼다. 실패도 캐시하지 않게 no-store로 준다. */
    private fun respond(outcome: AdminLoginOutcome): ResponseEntity<CommonResponse<AdminMeResponse>> =
        when (outcome) {
            is AdminLoginOutcome.Succeeded ->
                ResponseEntity
                    .ok()
                    .cacheControl(CacheControl.noStore())
                    .header(
                        HttpHeaders.SET_COOKIE,
                        sessionCookie(outcome.session.token),
                    ).body(CommonResponse.success(AdminMeResponse(outcome.account.id, outcome.account.email, outcome.account.role)))
            AdminLoginOutcome.Failed -> fail(AdminAuthErrorCode.LOGIN_FAILED)
            AdminLoginOutcome.PasswordChangeRequired -> fail(AdminAuthErrorCode.PASSWORD_CHANGE_REQUIRED)
            AdminLoginOutcome.TemporaryExpired -> fail(AdminAuthErrorCode.TEMPORARY_PASSWORD_EXPIRED)
            is AdminLoginOutcome.RateLimited -> fail(AdminAuthErrorCode.LOGIN_RATE_LIMITED, retryAfterSeconds = outcome.retryAfterSeconds)
            is AdminLoginOutcome.PolicyViolation ->
                fail(
                    AdminAuthErrorCode.PASSWORD_POLICY_VIOLATION,
                    "${AdminAuthErrorCode.PASSWORD_POLICY_VIOLATION.message} ${outcome.rule.message}",
                )
        }

    private fun sessionCookie(token: String): String =
        AdminSessionCookie.issue(token, adminProperties.sessionValidity, httpProperties.refreshCookieSecure).toString()

    private fun <T> fail(
        code: AdminAuthErrorCode,
        message: String = code.message,
        retryAfterSeconds: Long? = null,
    ): ResponseEntity<CommonResponse<T>> {
        val builder = ResponseEntity.status(code.httpStatus).cacheControl(CacheControl.noStore())
        retryAfterSeconds?.let { builder.header(HttpHeaders.RETRY_AFTER, it.toString()) }
        return builder.body(CommonResponse.fail(code.code, message, MDC.get("traceId"), retryAfterSeconds))
    }
}
