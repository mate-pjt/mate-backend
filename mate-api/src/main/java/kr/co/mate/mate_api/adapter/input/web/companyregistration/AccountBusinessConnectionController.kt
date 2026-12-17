package kr.co.mate.mate_api.adapter.input.web.companyregistration

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import kr.co.mate.mate_api.adapter.input.web.companyregistration.request.CreateAccountBusinessConnectionRequest
import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.AccountBusinessConnectionResponse
import kr.co.mate.mate_api.adapter.input.web.companyregistration.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyregistration.ClearCurrentAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionCommand
import kr.co.mate.mate_api.application.port.input.companyregistration.CreateAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.application.port.input.companyregistration.GetCurrentAccountBusinessConnectionUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** ACTIVE JWT Account의 번호-only 사업자 연결을 생성·조회·해제하는 사용자 API다. */
@Tag(name = "사업자 연결 API", description = "가입 중 사업자 연결과 회사 프로필 보강 진행 상태 API")
@RestController
@RequestMapping("/api/v1/account-business-connections")
class AccountBusinessConnectionController(
    private val createUseCase: CreateAccountBusinessConnectionUseCase,
    private val getCurrentUseCase: GetCurrentAccountBusinessConnectionUseCase,
    private val clearCurrentUseCase: ClearCurrentAccountBusinessConnectionUseCase,
) {
    @Operation(summary = "사업자 연결 생성", description = "연결과 정확히 3개 step의 SIGNUP 보강 run을 원자적으로 생성하거나 replay한다.")
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "사업자 연결 및 보강 run 생성 또는 replay"),
        ApiResponse(responseCode = "409", description = "idempotency key 또는 활성 연결 충돌"),
    )
    @PostMapping(consumes = [MediaType.APPLICATION_JSON_VALUE], produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
        @Valid @RequestBody request: CreateAccountBusinessConnectionRequest,
    ): ResponseEntity<CommonResponse<AccountBusinessConnectionResponse>> {
        val result =
            createUseCase.create(
                CreateAccountBusinessConnectionCommand(
                    principal.accountId,
                    idempotencyKey,
                    request.businessNumber,
                ),
            )
        return ResponseEntity
            .status(HttpStatus.CREATED)
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toResponse()))
    }

    @Operation(summary = "현재 사업자 연결 조회", description = "1초 polling에 필요한 현재 연결과 enrichmentRun 진행률을 반환한다.")
    @ApiResponse(responseCode = "404", description = "현재 활성 사업자 연결 없음")
    @GetMapping("/current", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getCurrent(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<AccountBusinessConnectionResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(getCurrentUseCase.get(principal.accountId).toResponse()))

    /**
     * 요청 처리 시점의 활성 연결을 ID 확인 없이 해제한다.
     *
     * @param principal 액세스 토큰으로 인증한 계정
     * @return 해제했거나 이미 활성 연결이 없으면 200
     */
    @Operation(summary = "현재 사업자 연결 해제", description = "연결 이력은 보존하고 실행 중인 보강 run을 취소한다.")
    @DeleteMapping("/current", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun clearCurrent(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<Unit>> {
        clearCurrentUseCase.clear(principal.accountId, expectedConnectionId = null)
        return ResponseEntity.ok(CommonResponse.success())
    }

    /**
     * 화면에서 확인한 연결 ID를 경로로 받는다. 다른 연결이 활성 상태이면 409를 반환한다.
     *
     * @param principal 액세스 토큰으로 인증한 계정
     * @param connectionId 사업자 연결 생성 또는 조회 응답에서 받은 ID
     * @return 해제했거나 이미 활성 연결이 없으면 200
     */
    @Operation(summary = "지정한 사업자 연결 해제", description = "현재 계정에서 확인한 연결만 해제한다. 활성 연결이 없어도 성공한다.")
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "해제 완료 또는 활성 연결 없음"),
        ApiResponse(responseCode = "400", description = "연결 ID의 UUID 형식 오류"),
        ApiResponse(responseCode = "409", description = "다른 활성 연결이 있거나 계정이 비활성 상태"),
    )
    @DeleteMapping("/{connectionId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun clearById(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable connectionId: UUID,
    ): ResponseEntity<CommonResponse<Unit>> {
        clearCurrentUseCase.clear(principal.accountId, connectionId)
        return ResponseEntity.ok(CommonResponse.success())
    }
}
