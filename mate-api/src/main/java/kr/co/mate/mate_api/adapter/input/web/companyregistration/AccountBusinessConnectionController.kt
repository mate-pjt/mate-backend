package kr.co.mate.mate_api.adapter.input.web.companyregistration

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
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** ACTIVE JWT Account의 번호-only 사업자 연결을 생성·조회·해제하는 사용자 API다. */
@RestController
@RequestMapping("/api/v1/account-business-connections")
class AccountBusinessConnectionController(
    private val createUseCase: CreateAccountBusinessConnectionUseCase,
    private val getCurrentUseCase: GetCurrentAccountBusinessConnectionUseCase,
    private val clearCurrentUseCase: ClearCurrentAccountBusinessConnectionUseCase,
) {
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
        return ResponseEntity.status(HttpStatus.CREATED).body(CommonResponse.success(result.toResponse()))
    }

    @GetMapping("/current", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun getCurrent(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<AccountBusinessConnectionResponse>> =
        ResponseEntity.ok(CommonResponse.success(getCurrentUseCase.get(principal.accountId).toResponse()))

    /** connection 이력은 보존하되 파생 filter와 실행 중인 보강 job만 해제한다. */
    @DeleteMapping("/current", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun clearCurrent(
        @AuthenticationPrincipal principal: AccountPrincipal,
    ): ResponseEntity<CommonResponse<Unit>> {
        clearCurrentUseCase.clear(principal.accountId)
        return ResponseEntity.ok(CommonResponse.success())
    }
}
