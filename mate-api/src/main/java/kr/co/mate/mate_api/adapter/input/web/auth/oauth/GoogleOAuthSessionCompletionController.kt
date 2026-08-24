package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import kr.co.mate.mate_api.adapter.input.web.auth.AuthenticationRequestOriginValidator
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Google callback의 completion cookie를 표준 refresh cookie와 access 응답으로 승격한다. */
@RestController
@RequestMapping("/api/v1/auth/oauth/google/session-completions")
@Tag(name = "Google 소셜 인증 API", description = "Google callback session 완료 API")
class GoogleOAuthSessionCompletionController(
    private val useCase: InitialBrowserSessionCompletionUseCase,
    private val originValidator: AuthenticationRequestOriginValidator,
    private val completionCookies: OAuthSessionCompletionCookieWriter,
    private val refreshCookies: RefreshTokenCookieWriter,
    private val jwtProperties: JwtProperties,
) {
    /** exact Origin과 초기 session credential을 검증한 뒤 표준 refresh cookie로 한 번 승격한다. */
    @Operation(summary = "Google 기존 계정 session 완료")
    @ApiResponses(
        ApiResponse(responseCode = "401", description = "유효하지 않거나 만료된 completion session"),
        ApiResponse(responseCode = "403", description = "허용되지 않은 Origin 또는 비활성 계정"),
    )
    @PostMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun complete(
        @CookieValue(name = OAuthSessionCompletionCookieWriter.COOKIE_NAME, required = false) completionToken: String?,
        request: HttpServletRequest,
        response: HttpServletResponse,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        originValidator.validate(request)
        val result =
            try {
                useCase.complete(InitialBrowserSessionCompletionCommand(completionToken))
            } catch (exception: MateException) {
                response.addHeader(HttpHeaders.SET_COOKIE, completionCookies.clear().toString())
                throw exception
            }
        val builder =
            ResponseEntity
                .ok()
                .header(HttpHeaders.SET_COOKIE, completionCookies.clear().toString())
        refreshCookies.write(result.refreshToken, result.refreshExpiresAt)?.let { cookie ->
            builder.header(HttpHeaders.SET_COOKIE, cookie.toString())
        }
        return builder.body(CommonResponse.success(result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)))
    }
}
