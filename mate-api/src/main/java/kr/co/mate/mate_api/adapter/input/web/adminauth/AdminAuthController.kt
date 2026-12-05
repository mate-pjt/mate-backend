package kr.co.mate.mate_api.adapter.input.web.adminauth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginResult
import kr.co.mate.mate_api.application.port.input.adminauth.AdminLoginUseCase
import kr.co.mate.mate_api.application.port.input.adminauth.AdminSessionUseCase
import kr.co.mate.mate_api.application.port.input.auth.oauth.GoogleOAuthCallbackCommand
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
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.security.core.Authentication
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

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
 * 관리자 화면의 Google 로그인·로그아웃과 현재 운영자 조회를 HTTP로 연결한다.
 *
 * 세션 원문은 HttpOnly 쿠키로만 주고받아 화면 스크립트가 볼 수 없다. Google 콜백은 관리자 화면 주소 아래에서 받으므로
 * 세션 쿠키도 관리자 화면 주소에 저장된다.
 */
@Tag(name = "관리자 로그인", description = "운영자가 자기 Google 계정으로 관리자 화면에 로그인하고 로그아웃합니다.")
@RestController
class AdminAuthController(
    private val login: AdminLoginUseCase,
    private val sessions: AdminSessionUseCase,
    private val adminProperties: AdminAuthProperties,
    private val httpProperties: AuthenticationHttpProperties,
    private val clock: Clock,
) {
    /**
     * 관리자 로그인 시도를 만들고 Google 로그인 화면으로 보낸다. 브라우저가 이 주소로 직접 이동해야 한다.
     * @param returnTo 로그인 뒤 관리자 화면 안에서 이동할 경로. 없거나 안전하지 않으면 /
     * @return 시도 쿠키를 담고 Google로 보내는 302 응답
     */
    @Operation(summary = "관리자 Google 로그인 시작")
    @GetMapping("/api/v1/admin/auth/google/authorizations")
    fun authorize(
        @RequestParam(required = false) returnTo: String?,
    ): ResponseEntity<Void> {
        val started = login.start(returnTo)
        // 진행 중인 시도는 하나만 둔다. 새로 시작하면 같은 이름의 쿠키를 덮어쓴다.
        val attempt =
            attemptCookie("${started.flowId}.${started.browserBinding}")
                .maxAge(Duration.between(OffsetDateTime.now(clock), started.expiresAt))
                .build()
        return redirect(started.authorizationUri).header(HttpHeaders.SET_COOKIE, attempt.toString()).build()
    }

    /**
     * Google 콜백을 처리하고 항상 관리자 화면으로 돌려보낸다. 시도 쿠키는 결과와 관계없이 지운다.
     * @param code Google 인증 코드. 취소하면 없다.
     * @param state 시작 때 Google에 보낸 요청 확인값
     * @param error Google이 알린 취소·실패 값
     * @param request 시도 쿠키를 읽을 요청
     * @return 성공하면 세션 쿠키와 함께 관리자 화면의 returnTo로, 실패하면 /login?error=코드로 보내는 302 응답
     */
    @Operation(summary = "관리자 Google 로그인 callback")
    @GetMapping("/api/v1/admin/auth/google/callback")
    fun callback(
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) error: String?,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        val result = login.complete(GoogleOAuthCallbackCommand(code, state, readAttempt(request), error))
        val origin = requireNotNull(adminProperties.adminOrigin)
        val clearAttempt = attemptCookie("").maxAge(Duration.ZERO).build()
        return when (result) {
            is AdminLoginResult.LoggedIn -> {
                val session =
                    AdminSessionCookie.issue(
                        result.sessionToken,
                        Duration.between(OffsetDateTime.now(clock), result.expiresAt),
                        httpProperties.refreshCookieSecure,
                    )
                redirect(URI.create(origin + result.returnTo))
                    .header(HttpHeaders.SET_COOKIE, clearAttempt.toString(), session.toString())
                    .build()
            }

            is AdminLoginResult.Failed -> {
                val loginPage =
                    UriComponentsBuilder
                        .fromUriString(origin)
                        .path(LOGIN_PATH)
                        .queryParam("error", result.errorCode.code)
                        .build()
                        .encode()
                        .toUri()
                redirect(loginPage).header(HttpHeaders.SET_COOKIE, clearAttempt.toString()).build()
            }
        }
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

    /** 캐시와 Referer 전달을 막은 302 응답을 만든다. 이동 주소에 비밀값이 남지 않게 한다. */
    private fun redirect(location: URI): ResponseEntity.BodyBuilder =
        ResponseEntity
            .status(HttpStatus.FOUND)
            .location(location)
            .cacheControl(CacheControl.noStore())
            .header("Referrer-Policy", "no-referrer")

    /** Google에서 돌아오는 이동에도 실리도록 SameSite=Lax로, 로그인 경로에만 보내는 시도 쿠키다. */
    private fun attemptCookie(value: String): ResponseCookie.ResponseCookieBuilder =
        ResponseCookie
            .from(ATTEMPT_COOKIE, value)
            .httpOnly(true)
            .secure(httpProperties.refreshCookieSecure)
            .sameSite("Lax")
            .path(ATTEMPT_COOKIE_PATH)

    /**
     * 시도 쿠키 "시도 ID.브라우저 확인값"을 읽는다. 형식이 틀리거나 없으면 빈 Map을 돌려줘 시도 확인 단계에서 거절되게 한다.
     */
    private fun readAttempt(request: HttpServletRequest): Map<UUID, String> {
        val raw =
            request.cookies
                .orEmpty()
                .singleOrNull { it.name == ATTEMPT_COOKIE }
                ?.value
                ?: return emptyMap()
        val flowText = raw.substringBefore('.', "")
        val binding = raw.substringAfter('.', "")
        val flowId = runCatching { UUID.fromString(flowText) }.getOrNull()?.takeIf { it.toString() == flowText }
        return if (flowId != null && BINDING_PATTERN.matches(binding)) mapOf(flowId to binding) else emptyMap()
    }

    private companion object {
        const val ATTEMPT_COOKIE = "mate_admin_oauth_attempt"
        const val ATTEMPT_COOKIE_PATH = "/api/v1/admin/auth/google"
        const val LOGIN_PATH = "/login"

        // 서버가 만든 32바이트 난수를 패딩 없는 Base64 URL로 표현하면 43자다.
        val BINDING_PATTERN = Regex("[A-Za-z0-9_-]{43}")
    }
}
