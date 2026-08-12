package kr.co.mate.mate_api.adapter.input.web.auth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import kr.co.mate.mate_api.adapter.input.web.auth.request.LoginRequest
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.application.port.input.auth.LoginUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 이메일·비밀번호로 단일 WEB session을 교체하고 브라우저 credential을 발급하는 API다. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "로그인 API", description = "이메일·비밀번호로 단일 WEB session을 발급하는 API")
class LoginController(
    private val useCase: LoginUseCase,
    private val cookieWriter: RefreshTokenCookieWriter,
    private val jwtProperties: JwtProperties,
    private val clientIpResolver: ClientIpResolver,
) {
    /** access JWT는 JSON body에, refresh credential은 host-only HttpOnly cookie에 담아 200으로 반환한다. */
    @Operation(summary = "비밀번호 로그인", description = "기존 WEB session을 교체하고 access JWT와 refresh cookie를 발급한다.")
    @ApiResponses(
        ApiResponse(responseCode = "401", description = "이메일 또는 비밀번호 불일치"),
        ApiResponse(responseCode = "403", description = "활성 상태가 아닌 계정"),
        ApiResponse(responseCode = "429", description = "이메일·IP 로그인 실패 제한 초과"),
    )
    @PostMapping("/login", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun login(
        @RequestBody request: LoginRequest,
        servletRequest: HttpServletRequest,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        val result = useCase.login(request.toCommand(clientIpResolver.resolve(servletRequest)))
        val builder = ResponseEntity.ok()
        cookieWriter.write(result.refreshToken, result.refreshExpiresAt)?.let {
            builder.header(HttpHeaders.SET_COOKIE, it.toString())
        }
        return builder.body(CommonResponse.success(result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)))
    }
}
