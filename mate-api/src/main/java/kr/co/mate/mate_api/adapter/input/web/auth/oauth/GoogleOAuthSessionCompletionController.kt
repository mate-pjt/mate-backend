package kr.co.mate.mate_api.adapter.input.web.auth.oauth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.adapter.input.web.auth.AuthenticationRequestOriginValidator
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionCommand
import kr.co.mate.mate_api.application.port.input.auth.InitialBrowserSessionCompletionUseCase
import kr.co.mate.mate_api.domain.auth.enums.SocialAuthProvider
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Google 전용 경로: 다른 공급자의 로그인 시도는 처리하지 않는다. */
@RestController
@RequestMapping("/api/v1/auth/oauth/google/session-completions")
@Tag(name = "Google 소셜 인증 API")
class GoogleOAuthSessionCompletionController(
    useCase: InitialBrowserSessionCompletionUseCase,
    originValidator: AuthenticationRequestOriginValidator,
    attemptCookies: OAuthAttemptCookieReader,
    attemptCookieWriter: OAuthAttemptCookieWriter,
    refreshCookies: RefreshTokenCookieWriter,
    jwtProperties: JwtProperties,
) : BrowserOAuthSessionCompletionController(
        useCase,
        originValidator,
        attemptCookies,
        attemptCookieWriter,
        refreshCookies,
        jwtProperties,
        SocialAuthProvider.GOOGLE,
    )

/** 네이버 전용 경로: 다른 공급자의 로그인 시도는 처리하지 않는다. 꺼진 서버에서도 경로는 있고 미설정 오류를 알린다. */
@RestController
@RequestMapping("/api/v1/auth/oauth/naver/session-completions")
@Tag(name = "네이버 소셜 인증 API")
class NaverOAuthSessionCompletionController(
    useCase: InitialBrowserSessionCompletionUseCase,
    originValidator: AuthenticationRequestOriginValidator,
    attemptCookies: OAuthAttemptCookieReader,
    attemptCookieWriter: OAuthAttemptCookieWriter,
    refreshCookies: RefreshTokenCookieWriter,
    jwtProperties: JwtProperties,
) : BrowserOAuthSessionCompletionController(
        useCase,
        originValidator,
        attemptCookies,
        attemptCookieWriter,
        refreshCookies,
        jwtProperties,
        SocialAuthProvider.NAVER,
    )

/** 경로에 고정된 공급자와 시도별 브라우저 확인값을 애플리케이션에 전달한다. */
abstract class BrowserOAuthSessionCompletionController(
    private val useCase: InitialBrowserSessionCompletionUseCase,
    private val originValidator: AuthenticationRequestOriginValidator,
    private val attemptCookies: OAuthAttemptCookieReader,
    private val attemptCookieWriter: OAuthAttemptCookieWriter,
    private val refreshCookies: RefreshTokenCookieWriter,
    private val jwtProperties: JwtProperties,
    private val provider: SocialAuthProvider,
) {
    /**
     * 필수 Origin·flowId와 해당 시도 쿠키를 전달하고 성공한 시도 쿠키만 삭제한다.
     * @param query 완료할 로그인 시도를 나타내는 소문자 표준 UUID 하나인 flowId
     * @param request Origin과 로그인 시도 쿠키를 포함한 브라우저 요청
     * @return 캐시하지 않는 인증 JSON, 표준 refresh 쿠키와 사용한 시도 쿠키 삭제 지시
     * @throws MateException 입력 오류는 400, Origin 오류는 403으로 노출하며 실패 시 쿠키를 변경하지 않는다.
     */
    @Operation(
        summary = "소셜 인증을 마친 기존 회원의 로그인 완료",
        description =
            "같은 인증 제공자 콜백의 flowId와 로그인 시작 Origin이 필요합니다. " +
                "브라우저는 mate_oauth_attempt_{flowId} 쿠키를 credentials: include로 전송해야 합니다. " +
                "성공 시 해당 시도를 한 번만 소비하고 access JSON과 refresh 쿠키를 발급합니다.",
        parameters = [
            Parameter(name = "flowId", `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid")),
            Parameter(name = "Origin", `in` = ParameterIn.HEADER, required = true, schema = Schema(type = "string")),
        ],
    )
    @ApiResponses(
        ApiResponse(responseCode = "400", description = "flowId 또는 시도 쿠키 형식 오류"),
        ApiResponse(responseCode = "401", description = "미인증·만료·소비된 로그인 시도 또는 브라우저 확인 실패"),
        ApiResponse(responseCode = "403", description = "시작 프론트와 다른 Origin 또는 비활성 회원"),
    )
    @PostMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun complete(
        @Parameter(hidden = true) @RequestParam query: MultiValueMap<String, String>,
        request: HttpServletRequest,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        val origin = originValidator.requireOrigin(request)
        val flowId = readOAuthFlowId(query)
        val binding =
            attemptCookies.read(request)[flowId]
                ?: throw MateException(AuthenticationErrorCode.SESSION_INVALID)
        val result = useCase.complete(InitialBrowserSessionCompletionCommand(flowId, binding, origin, provider))
        val builder =
            ResponseEntity
                .ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, attemptCookieWriter.clear(flowId).toString())
        refreshCookies.write(result.refreshToken, result.refreshExpiresAt)?.let { cookie ->
            builder.header(HttpHeaders.SET_COOKIE, cookie.toString())
        }
        return builder.body(CommonResponse.success(result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)))
    }
}
