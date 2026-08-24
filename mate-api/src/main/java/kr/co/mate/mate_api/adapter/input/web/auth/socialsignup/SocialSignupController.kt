package kr.co.mate.mate_api.adapter.input.web.auth.socialsignup

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.auth.RefreshTokenCookieWriter
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.CompleteSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.GetCurrentSocialSignupUseCase
import kr.co.mate.mate_api.application.port.input.auth.socialsignup.SocialSignupTerminalException
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.slf4j.MDC
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** HttpOnly 가입 ticket으로 Google 신규 가입 화면 조회와 원자적 가입 완료를 제공한다. */
@RestController
@RequestMapping("/api/v1/auth/social-signups")
@Tag(name = "소셜 회원가입 API", description = "Google 확인 profile과 현재 필수 약관으로 가입을 완료하는 API")
class SocialSignupController(
    private val getCurrentUseCase: GetCurrentSocialSignupUseCase,
    private val completeUseCase: CompleteSocialSignupUseCase,
    private val signupCookieWriter: SocialSignupCookieWriter,
    private val refreshCookieWriter: RefreshTokenCookieWriter,
    private val jwtProperties: JwtProperties,
) {
    /** body나 URL로 ticket을 노출하지 않고 현재 가입 거래를 조회한다. */
    @Operation(summary = "현재 소셜 가입 거래 조회")
    @GetMapping("/current", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun current(
        @CookieValue(name = SocialSignupCookieWriter.COOKIE_NAME, required = false) signupToken: String?,
    ): ResponseEntity<CommonResponse<SocialSignupCurrentResponse>> =
        try {
            ResponseEntity.ok(CommonResponse.success(getCurrentUseCase.getCurrent(signupToken).toResponse()))
        } catch (exception: SocialSignupTerminalException) {
            terminalResponse(exception)
        }

    /** Account·identity·약관·session 생성 후 signup cookie를 지우고 인증 결과를 201로 반환한다. */
    @Operation(summary = "소셜 회원가입 완료")
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun complete(
        @CookieValue(name = SocialSignupCookieWriter.COOKIE_NAME, required = false) signupToken: String?,
        @RequestBody request: CompleteSocialSignupRequest,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        val result =
            try {
                completeUseCase.complete(request.toCommand(signupToken))
            } catch (exception: SocialSignupTerminalException) {
                return terminalResponse(exception)
            }
        val builder =
            ResponseEntity
                .status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, signupCookieWriter.clear().toString())
        refreshCookieWriter.write(result.refreshToken, result.refreshExpiresAt)?.let {
            builder.header(HttpHeaders.SET_COOKIE, it.toString())
        }
        return builder.body(
            CommonResponse.success(result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)),
        )
    }

    /** 재사용 불가능한 ticket 오류에만 안정 code와 signup cookie 삭제를 결합한다. */
    private fun <T> terminalResponse(exception: SocialSignupTerminalException): ResponseEntity<CommonResponse<T>> {
        val errorCode = exception.errorCode
        return ResponseEntity
            .status(errorCode.httpStatus)
            .header(HttpHeaders.SET_COOKIE, signupCookieWriter.clear().toString())
            .body(CommonResponse.fail(errorCode.code, errorCode.message, MDC.get("traceId")))
    }
}
