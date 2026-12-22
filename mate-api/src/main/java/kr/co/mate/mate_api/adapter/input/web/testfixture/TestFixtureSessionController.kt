package kr.co.mate.mate_api.adapter.input.web.testfixture

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.auth.response.AuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.auth.response.toAuthenticationResponse
import kr.co.mate.mate_api.adapter.input.web.testfixture.request.TestFixtureSessionRequest
import kr.co.mate.mate_api.application.port.input.testfixture.StartTestFixtureSessionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.config.TestFixtureEnabled
import kr.co.mate.mate_api.global.config.properties.JwtProperties
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * 테스트 서버에서만 열리는 테스트 계정 로그인 API다. 소셜 로그인 없이 시나리오 API를 자동으로 부를 때 쓴다.
 *
 * refresh 쿠키는 쓰지 않는다. 다른 사이트가 브라우저를 테스트 계정으로 로그인시키는 일을 막기 위해서다.
 */
@Tag(name = "테스트 계정 API", description = "테스트 서버 전용. 정해 둔 테스트 계정으로 로그인")
@RestController
@RequestMapping("/api/v1/test-fixtures/sessions")
@TestFixtureEnabled
class TestFixtureSessionController(
    private val useCase: StartTestFixtureSessionUseCase,
    private val jwtProperties: JwtProperties,
) {
    /**
     * @param request 로그인할 테스트 계정 키
     * @return 캐시하지 않는 인증 JSON. 기존 로그인 응답과 모양이 같다.
     */
    @Operation(
        summary = "테스트 계정 로그인",
        description =
            "테스트 서버 전용. T1·T2·T3 테스트 계정으로 access token을 받는다. 계정이 없으면 만든다. " +
                "같은 계정의 기존 로그인 세션은 끊긴다. refresh 쿠키는 주지 않으므로 만료되면 다시 부른다.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "로그인 성공"),
        ApiResponse(responseCode = "400", description = "accountKey가 T1, T2, T3가 아님"),
        ApiResponse(responseCode = "403", description = "비활성 테스트 계정"),
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun start(
        @RequestBody request: TestFixtureSessionRequest,
    ): ResponseEntity<CommonResponse<AuthenticationResponse>> {
        val result = useCase.start(request.accountKey)
        return ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toAuthenticationResponse(jwtProperties.accessTokenValidity.seconds)))
    }
}
