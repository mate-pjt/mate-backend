package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.adapter.input.web.auth.AuthenticationRequestOriginValidator
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.adapter.input.web.auth.oauth.OAuthAttemptCookieReader
import kr.co.mate.mate_api.adapter.input.web.auth.oauth.OAuthAttemptCookieWriter
import kr.co.mate.mate_api.adapter.input.web.auth.oauth.readOAuthFlowId
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.GetCurrentSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupAttemptCommand
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import kr.co.mate.mate_api.global.exception.AuthenticationErrorCode
import org.slf4j.MDC
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.util.MultiValueMap
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 로그인 시작 시도 쿠키로 가입 정보를 조회하고 가입 완료 응답을 만드는 HTTP 경계다. */
@RestController
@RequestMapping("/api/v1/auth/social-signups")
@Tag(name = "소셜 회원가입 API", description = "Google 확인 프로필과 현재 필수 약관으로 가입을 완료하는 API")
class SocialSignupController(
    private val getCurrentUseCase: GetCurrentSocialSignupUseCase,
    private val completeUseCase: CompleteSocialSignupUseCase,
    private val originValidator: AuthenticationRequestOriginValidator,
    private val attemptCookies: OAuthAttemptCookieReader,
    private val attemptCookieWriter: OAuthAttemptCookieWriter,
    private val refreshCookieWriter: RefreshTokenCookieWriter,
    private val jwtProperties: JwtProperties,
) {
    /**
     * query·헤더·쿠키를 가입 조회 입력으로 전달하고 개인정보 응답의 캐시를 금지한다.
     * @param query 소문자 표준 UUID인 flowId를 정확히 하나 포함하는 query
     * @param request 필수 Origin과 해당 시도 쿠키를 가진 요청
     * @return 가입 화면 JSON. 가입 오류는 안정 오류 코드로 반환하며 쿠키를 변경하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException query·쿠키 형식은 400, Origin 오류는 403
     */
    @Operation(
        summary = "현재 소셜 가입 거래 조회",
        description = "가입 화면의 flowId와 시작 Origin, mate_oauth_attempt_{flowId} 쿠키가 필요합니다. credentials: include로 호출합니다.",
        parameters = [
            Parameter(name = "flowId", `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid")),
            Parameter(name = "Origin", `in` = ParameterIn.HEADER, required = true, schema = Schema(type = "string")),
        ],
    )
    @GetMapping("/current", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun current(
        @Parameter(hidden = true) @RequestParam query: MultiValueMap<String, String>,
        request: HttpServletRequest,
    ): ResponseEntity<CommonResponse<SocialSignupCurrentResponse>> =
        try {
            val result = getCurrentUseCase.getCurrent(attempt(query, request))
            ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(result.toResponse()))
        } catch (exception: SocialSignupTerminalException) {
            terminalResponse(exception)
        }

    /**
     * 가입 입력을 전달하고 성공한 시도 쿠키만 삭제하며 표준 refresh 쿠키를 발급한다.
     * @param query 가입할 로그인 시도를 나타내는 필수 단일 flowId
     * @param requestBody 사용자가 입력한 프로필·약관 동의 JSON
     * @param request 필수 Origin과 해당 시도 쿠키를 가진 요청
     * @return 201 인증 JSON·refresh 쿠키·사용한 시도 쿠키 삭제. 실패 응답은 쿠키를 변경하지 않는다.
     * @throws kr.co.mate.mate_api.global.exception.MateException query·쿠키 형식 또는 Origin·프로필·약관 오류
     */
    @Operation(
        summary = "소셜 회원가입 완료",
        description = "가입 화면의 flowId와 시작 Origin, mate_oauth_attempt_{flowId} 쿠키가 필요합니다. 성공 시 해당 쿠키를 삭제합니다.",
        parameters = [
            Parameter(name = "flowId", `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", format = "uuid")),
            Parameter(name = "Origin", `in` = ParameterIn.HEADER, required = true, schema = Schema(type = "string")),
        ],
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun complete(
        @Parameter(hidden = true) @RequestParam query: MultiValueMap<String, String>,
        @RequestBody requestBody: CompleteSocialSignupRequest,
        request: HttpServletRequest,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        val attempt: SocialSignupAttemptCommand
        val result =
            try {
                attempt = attempt(query, request)
                completeUseCase.complete(requestBody.toCommand(attempt))
            } catch (exception: SocialSignupTerminalException) {
                return terminalResponse(exception)
            }
        val builder =
            ResponseEntity
                .status(HttpStatus.CREATED)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.SET_COOKIE, attemptCookieWriter.clear(attempt.flowId).toString())
        refreshCookieWriter.write(result.refreshToken, result.refreshExpiresAt)?.let {
            builder.header(HttpHeaders.SET_COOKIE, it.toString())
        }
        return builder.body(CommonResponse.success(result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)))
    }

    /** 브라우저의 Origin을 검사하고 화면이 지정한 시도의 쿠키만 선택한다. */
    private fun attempt(
        query: MultiValueMap<String, String>,
        request: HttpServletRequest,
    ): SocialSignupAttemptCommand {
        val origin = originValidator.requireOrigin(request)
        val flowId = readOAuthFlowId(query)
        val binding =
            attemptCookies.read(request)[flowId]
                ?: throw SocialSignupTerminalException(AuthenticationErrorCode.SOCIAL_SIGNUP_INVALID)
        return SocialSignupAttemptCommand(flowId, binding, origin)
    }

    /** 검증에 실패한 flowId만으로 유효한 다른 시도 쿠키를 지우지 않고 안정 오류만 반환한다. */
    private fun <T> terminalResponse(exception: SocialSignupTerminalException): ResponseEntity<CommonResponse<T>> {
        val errorCode = exception.errorCode
        return ResponseEntity
            .status(errorCode.httpStatus)
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.fail(errorCode.code, errorCode.message, MDC.get("traceId")))
    }
}
