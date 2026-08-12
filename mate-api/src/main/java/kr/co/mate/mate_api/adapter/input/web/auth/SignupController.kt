package kr.co.mate.mate_api.adapter.input.web.auth

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.auth.request.SignupRequest
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.application.port.input.auth.SignupUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** 가입 권한을 Account·WEB session으로 교환하고 브라우저 credential을 발급하는 API다. */
@RestController
@RequestMapping("/api/v1/auth")
@Tag(name = "회원가입 API", description = "인증된 가입 토큰으로 Account와 WEB session을 생성하는 API")
class SignupController(
    private val useCase: SignupUseCase,
    private val cookieWriter: RefreshTokenCookieWriter,
    private val jwtProperties: JwtProperties,
) {
    /** access JWT는 JSON body에, refresh credential은 host-only HttpOnly cookie에 담아 201로 반환한다. */
    @Operation(summary = "회원가입", description = "일회용 가입 토큰과 비밀번호로 계정 및 브라우저 세션을 생성한다.")
    @ApiResponses(
        ApiResponse(responseCode = "400", description = "유효하지 않거나 이미 소비된 가입 권한"),
        ApiResponse(responseCode = "409", description = "이미 가입된 이메일"),
        ApiResponse(responseCode = "410", description = "만료된 가입 권한"),
    )
    @PostMapping("/signup", consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun signup(
        @RequestBody request: SignupRequest,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        val result = useCase.signup(request.toCommand())
        val response = result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)
        val builder = ResponseEntity.status(HttpStatus.CREATED)
        cookieWriter.write(result.refreshToken, result.refreshExpiresAt)?.let {
            builder.header(HttpHeaders.SET_COOKIE, it.toString())
        }
        return builder.body(CommonResponse.success(response))
    }
}
