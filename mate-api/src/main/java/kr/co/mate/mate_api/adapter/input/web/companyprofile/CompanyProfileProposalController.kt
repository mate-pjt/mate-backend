package kr.co.mate.mate_api.adapter.input.web.companyprofile

import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import kr.co.mate.mate_api.adapter.input.web.companyprofile.request.CompanyProfileProposalDecisionRequest
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyProfileProposalDecisionResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.CompanyProfileProposalPageResponse
import kr.co.mate.mate_api.adapter.input.web.companyprofile.response.toProposalResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalDecisionOutcome
import kr.co.mate.mate_api.application.port.input.companyprofile.CompanyProfileProposalItemDecisionCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.DecideCompanyProfileChangeProposalUseCase
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsCommand
import kr.co.mate.mate_api.application.port.input.companyprofile.GetCompanyProfileChangeProposalsUseCase
import kr.co.mate.mate_api.domain.companyprofile.projection.CompanyProfileProposalStatus
import kr.co.mate.mate_api.domain.companyprofile.proposal.CompanyCapabilityProposalField
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.CompanyProfileProposalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.slf4j.MDC
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** active company ADMIN의 profile 변경 제안 조회와 원자 batch 결정을 제공한다. */
@Tag(name = "회사 프로필 변경 제안 API", description = "회사 ADMIN의 외부 프로필 변경 제안 조회와 원자 batch 결정 API")
@Validated
@RestController
@RequestMapping("/api/v1/companies/{companyId}/profile-change-proposals")
class CompanyProfileProposalController(
    private val queryUseCase: GetCompanyProfileChangeProposalsUseCase,
    private val decisionUseCase: DecideCompanyProfileChangeProposalUseCase,
) {
    /** actionable default 또는 exact status의 bounded proposal page를 반환한다. */
    @Operation(
        summary = "회사 프로필 변경 제안 조회",
        description = "status 미지정 시 PENDING과 PARTIALLY_DECIDED를, 지정 시 exact status를 반환한다.",
    )
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @RequestParam(required = false) status: CompanyProfileProposalStatus?,
        @RequestParam(defaultValue = "0") @Min(0) page: Int,
        @RequestParam(defaultValue = "2") @Min(1) @Max(2) size: Int,
    ): ResponseEntity<CommonResponse<CompanyProfileProposalPageResponse>> =
        ResponseEntity
            .ok()
            .cacheControl(CacheControl.noStore())
            .body(
                CommonResponse.success(
                    queryUseCase
                        .get(GetCompanyProfileChangeProposalsCommand(principal.accountId, companyId, status, page, size))
                        .toProposalResponse(),
                ),
            )

    /**
     * 한 제안의 결정을 한 번에 처리하고 남은 변경값을 포함한 최신 상태를 반환한다.
     *
     * @param principal 결정을 요청한 인증 계정
     * @param companyId 변경 제안을 검토할 회사
     * @param proposalId 요청 항목이 모두 속하는 제안
     * @param request 항목별 결정과 조회한 버전, 시공능력 중 한 값만 수락할 경우 그 선택값
     * @return 결정 결과 또는 버전 충돌 시 최신 제안과 사유
     * @throws MateException 선택값이 허용되지 않거나 결정 권한이 없을 때
     */
    @Operation(
        summary = "회사 프로필 변경 제안 결정",
        description = "1~100개 항목을 한 번에 결정합니다. 시공능력 중 한 값만 수락하면 다른 값은 대기로 남습니다.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "400", description = "항목, 결정 또는 선택값이 유효하지 않음"),
        ApiResponse(responseCode = "404", description = "회사에 속한 proposal을 찾을 수 없음"),
        ApiResponse(responseCode = "409", description = "item version·결정 상태·target version 충돌과 최신 상태"),
    )
    @PostMapping(
        "/{proposalId}/decisions",
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = [MediaType.APPLICATION_JSON_VALUE],
    )
    fun decide(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable companyId: Long,
        @PathVariable proposalId: UUID,
        @Valid @RequestBody request: CompanyProfileProposalDecisionRequest,
    ): ResponseEntity<CommonResponse<CompanyProfileProposalDecisionResponse>> {
        val outcome =
            decisionUseCase.decide(
                DecideCompanyProfileChangeProposalCommand(
                    principal.accountId,
                    companyId,
                    proposalId,
                    request.items.map { item ->
                        // 숫자가 열거형 순서로 해석되지 않도록 이름이 정확히 일치할 때만 변환한다.
                        val selected =
                            item.acceptedCapabilityField?.let { name ->
                                CompanyCapabilityProposalField.entries.find { it.name == name }
                                    ?: throw MateException(CompanyProfileProposalErrorCode.INVALID_DECISION)
                            }
                        CompanyProfileProposalItemDecisionCommand(item.itemId, item.decision, item.expectedVersion, selected)
                    },
                ),
            )
        return when (outcome) {
            is CompanyProfileProposalDecisionOutcome.Completed ->
                ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                    CommonResponse.success(CompanyProfileProposalDecisionResponse(null, outcome.latest.toProposalResponse())),
                )
            is CompanyProfileProposalDecisionOutcome.Conflict -> conflict(outcome)
        }
    }

    private fun conflict(
        outcome: CompanyProfileProposalDecisionOutcome.Conflict,
    ): ResponseEntity<CommonResponse<CompanyProfileProposalDecisionResponse>> {
        val error = CompanyProfileProposalErrorCode.CONFLICT
        val data = CompanyProfileProposalDecisionResponse(outcome.reason, outcome.latest.toProposalResponse())
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .cacheControl(CacheControl.noStore())
            .body(CommonResponse.failWithData(data, error.code, error.message, MDC.get("traceId")))
    }
}
