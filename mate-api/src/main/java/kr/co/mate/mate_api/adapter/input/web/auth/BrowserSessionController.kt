package kr.co.mate.mate_api.adapter.input.web.auth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.application.port.input.auth.LogoutCommand
import kr.co.mate.mate_api.application.port.input.auth.LogoutUseCase
import kr.co.mate.mate_api.application.port.input.auth.RefreshCommand
import kr.co.mate.mate_api.application.port.input.auth.RefreshUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 브라우저 refresh cookie를 회전하거나 폐기하고 cookie 수명과 공통 응답을 HTTP에 반영한다. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "브라우저 세션 API", description = "refresh cookie 회전과 현재 WEB session 로그아웃 API")
class BrowserSessionController(
    private val refreshUseCase: RefreshUseCase,
    private val logoutUseCase: LogoutUseCase,
    private val originValidator: AuthenticationRequestOriginValidator,
    private val cookieWriter: RefreshTokenCookieWriter,
    private val jwtProperties: JwtProperties,
) {
    /** 유효한 Origin과 refresh cookie를 새 access JWT 및 같은 session의 새 cookie로 교환한다. */
    @Operation(summary = "브라우저 세션 갱신", description = "refresh cookie를 회전하고 새 access JWT를 발급한다.")
    @ApiResponses(
        ApiResponse(responseCode = "401", description = "유효하지 않거나 교체된 브라우저 세션"),
        ApiResponse(responseCode = "403", description = "허용되지 않은 Origin 또는 비활성 계정"),
    )
    @PostMapping("/token/refresh", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun refresh(
        @CookieValue(name = RefreshTokenCookieWriter.COOKIE_NAME, required = false) refreshToken: String?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        originValidator.validate(request)
        val result =
            try {
                refreshUseCase.refresh(RefreshCommand(refreshToken))
            } catch (exception: MateException) {
                if (exception.errorCode in COOKIE_CLEARING_REFRESH_ERRORS) {
                    response.addHeader(HttpHeaders.SET_COOKIE, cookieWriter.clear().toString())
                }
                throw exception
            }
        val builder = ResponseEntity.ok()
        cookieWriter.write(result.refreshToken, result.refreshExpiresAt)?.let {
            builder.header(HttpHeaders.SET_COOKIE, it.toString())
        }
        return builder.body(CommonResponse.success(result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)))
    }

    /** cookie 유무·형식과 무관하게 멱등 200을 반환하되 Origin 오류에는 cookie도 변경하지 않는다. */
    @Operation(summary = "현재 브라우저 로그아웃", description = "일치하는 refresh cookie의 WEB session을 폐기하고 cookie를 삭제한다.")
    @ApiResponses(
        ApiResponse(responseCode = "403", description = "허용되지 않은 Origin"),
    )
    @PostMapping("/logout", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun logout(
        @CookieValue(name = RefreshTokenCookieWriter.COOKIE_NAME, required = false) refreshToken: String?,
        request: HttpServletRequest,
    ): ResponseEntity<CommonResponse<Unit>> {
        originValidator.validate(request)
        logoutUseCase.logout(LogoutCommand(refreshToken))
        return ResponseEntity
            .ok()
            .header(HttpHeaders.SET_COOKIE, cookieWriter.clear().toString())
            .body(CommonResponse.success())
    }

    private companion object {
        val COOKIE_CLEARING_REFRESH_ERRORS =
            setOf(
                AuthenticationErrorCode.SESSION_INVALID,
                AuthenticationErrorCode.SESSION_REPLACED,
                AuthenticationErrorCode.AUTHENTICATION_ACCOUNT_NOT_ACTIVE,
            )
    }
}
