package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyProfileEnrichmentRunResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.CreateCompanyProfileAdminRefreshRunUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileEnrichmentRunStatusCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileEnrichmentRunStatusUseCase
import kr.co.mate.mate_api.global.common.CommonResponse
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** active company ADMIN에게 refresh 시작과 redacted polling 상태를 제공한다. */
@Tag(name = "회사 프로필 보강 API", description = "회사 ADMIN의 프로필 refresh 실행과 polling 상태 API")
@RestController
@RequestMapping("/api/v1/companies/{companyId}/profile-enrichment-runs")
class CompanyProfileEnrichmentRunController(
    private val createUseCase: CreateCompanyProfileAdminRefreshRunUseCase,
    private val statusUseCase: GetCompanyProfileEnrichmentRunStatusUseCase,
) {
    /** active ADMIN의 account-scoped idempotency key로 refresh run을 시작하거나 replay한다. */
    @Operation(summary = "회사 프로필 보강 시작", description = "ADMIN refresh run을 생성하거나 같은 요청을 replay한다.")
    @ApiResponses(
        ApiResponse(responseCode = "202", description = "보강 run 생성 또는 active run 공유"),
        ApiResponse(responseCode = "409", description = "idempotency key 또는 run 상태 충돌"),
    )
    @PostMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun create(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @RequestHeader("Idempotency-Key") idempotencyKey: UUID,
    ): ResponseEntity<CommonResponse<CompanyProfileEnrichmentRunResponse>> {
        val result =
            createUseCase.create(
                CreateCompanyProfileAdminRefreshRunCommand(
                    accountId = principal.accountId,
                    companyId = companyId,
                    idempotencyKey = idempotencyKey,
                ),
            )
        return ResponseEntity
            .status(HttpStatus.ACCEPTED)
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.success(result.toResponse()))
    }

    /** active ADMIN에게 같은 회사 run의 redacted polling 상태를 반환한다. */
    @Operation(summary = "회사 프로필 보강 상태 조회", description = "source 실패 원문 없이 step별 진행 상태를 반환한다.")
    @ApiResponse(responseCode = "404", description = "회사에 속한 보강 run을 찾을 수 없음")
    @GetMapping("/{runId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun status(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @PathVariable runId: UUID,
    ): ResponseEntity<CommonResponse<CompanyProfileEnrichmentRunResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    statusUseCase
                        .get(
                            GetCompanyProfileEnrichmentRunStatusCommand(
                                accountId = principal.accountId,
                                companyId = companyId,
                                runId = runId,
                            ),
                        ).toResponse(),
                ),
            )
}
