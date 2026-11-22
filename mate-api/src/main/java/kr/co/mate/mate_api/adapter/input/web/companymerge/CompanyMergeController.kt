package kr.co.mate.mate_api.adapter.input.web.companymerge

import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.CompanyMergeMemberDraftRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.CompanyMergeRevisionRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.DecideCompanyMergeManualSettingsRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.DecideCompanyMergeMemberRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.DecideCompanyMergeMembersRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.ProposeCompanyMergeRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.RejectCompanyMergeRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.RequestCompanyMergeRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.RespondToCompanyMergeProposalRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.request.SubmitCompanyMergeContactRequest
import kr.co.mate.mate_api.adapter.input.web.companymerge.response.toResponse
import kr.co.mate.mate_api.application.port.input.auth.AccountPrincipal
import kr.co.mate.mate_api.application.port.input.companymerge.ApproveCompanyMergeRepresentativesCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeContactUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDraftCommand
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberSelector
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeManualSettingsCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMemberCommand
import kr.co.mate.mate_api.application.port.input.companymerge.DecideCompanyMergeMembersCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FinalizeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.FindCurrentCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.FindCurrentCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseQuery
import kr.co.mate.mate_api.application.port.input.companymerge.GetCompanyMergeCaseUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ProposeCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.ProposeCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.RejectCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RequestCompanyMergeCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RequestCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.RespondToCompanyMergeProposalCommand
import kr.co.mate.mate_api.application.port.input.companymerge.RespondToCompanyMergeProposalUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.ReviewCompanyMergeUseCase
import kr.co.mate.mate_api.application.port.input.companymerge.SubmitCompanyMergeContactCommand
import kr.co.mate.mate_api.global.common.CommonResponse
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** source 요청과 verified reviewer의 상세 검토를 하나의 case API로 제공한다. */
@Validated
@RestController
class CompanyMergeController(
    private val getUseCase: GetCompanyMergeCaseUseCase,
    private val findCurrentUseCase: FindCurrentCompanyMergeCaseUseCase,
    private val requestUseCase: RequestCompanyMergeUseCase,
    private val reviewUseCase: ReviewCompanyMergeUseCase,
    private val contactUseCase: CompanyMergeContactUseCase,
    private val proposalUseCase: ProposeCompanyMergeUseCase,
    private val proposalResponseUseCase: RespondToCompanyMergeProposalUseCase,
) {
    @GetMapping("/api/v1/companies/{companyId}/merge-cases/current", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun current(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
    ): ResponseEntity<*> {
        val result =
            findCurrentUseCase.find(FindCurrentCompanyMergeCaseQuery(principal.accountId, companyId))
                ?: return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build<Void>()
        return ok(result.toResponse())
    }

    @GetMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}", produces = [MediaType.APPLICATION_JSON_VALUE])
    fun get(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
    ) = ok(getUseCase.get(GetCompanyMergeCaseQuery(principal.accountId, companyId, caseId)).toResponse())

    /**
     * 제안 JSON을 application 입력으로 변환하고 기존 case 응답 형식으로 반환한다.
     *
     * @param principal 인증된 요청 계정
     * @param companyId 제안하는 인증 회사의 경로 식별값
     * @param caseId 제안할 case의 경로 식별값
     * @param request 검증된 revision과 선택 메시지
     * @return HTTP 200, no-store인 CommonResponse case 응답
     */
    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/proposals", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun propose(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: ProposeCompanyMergeRequest,
    ) = ok(
        proposalUseCase
            .propose(
                ProposeCompanyMergeCommand(principal.accountId, companyId, caseId, request.expectedRevision, request.message),
            ).toResponse(),
    )

    /**
     * 수락·거절 JSON을 application 입력으로 변환한다.
     *
     * @param principal 인증된 요청 계정
     * @param companyId 응답하는 source 회사의 경로 식별값
     * @param caseId 응답할 case의 경로 식별값
     * @param request 검증된 revision과 실제 응답
     * @return HTTP 200, no-store인 CommonResponse case 응답
     */
    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/proposal-responses", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun respondToProposal(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: RespondToCompanyMergeProposalRequest,
    ) = ok(
        proposalResponseUseCase
            .respond(
                RespondToCompanyMergeProposalCommand(
                    principal.accountId,
                    companyId,
                    caseId,
                    request.expectedRevision,
                    request.decision,
                    request.reason,
                    request.roundId,
                ),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/request", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun request(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: RequestCompanyMergeRequest,
    ) = ok(
        requestUseCase
            .request(
                RequestCompanyMergeCommand(principal.accountId, companyId, caseId, request.expectedRevision, request.message),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/members/{membershipId}/decision")
    fun decideMember(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @PathVariable @Positive membershipId: Long,
        @Valid @RequestBody request: DecideCompanyMergeMemberRequest,
    ) = ok(
        reviewUseCase
            .decideMember(
                DecideCompanyMergeMemberCommand(
                    principal.accountId,
                    companyId,
                    caseId,
                    membershipId,
                    request.expectedRevision,
                    request.decision,
                    request.draft?.toCommand(),
                ),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/members/decision")
    fun decideMembers(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: DecideCompanyMergeMembersRequest,
    ) = ok(
        reviewUseCase
            .decideMembers(
                DecideCompanyMergeMembersCommand(
                    principal.accountId,
                    companyId,
                    caseId,
                    request.expectedRevision,
                    request.toSelector(),
                    request.decision,
                    request.draft?.toCommand(),
                ),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/manual-settings/decision")
    fun decideManualSettings(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: DecideCompanyMergeManualSettingsRequest,
    ) = ok(
        reviewUseCase
            .decideManualSettings(
                DecideCompanyMergeManualSettingsCommand(principal.accountId, companyId, caseId, request.expectedRevision, request.decision),
            ).toResponse(),
    )

    /** 같은 회사 검토에서는 최초 인증자이면서 기존 대표자인 actor만 이 endpoint를 사용할 수 있다. */
    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/representative-approval")
    fun approveRepresentatives(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: CompanyMergeRevisionRequest,
    ) = ok(
        reviewUseCase
            .approveRepresentatives(
                ApproveCompanyMergeRepresentativesCommand(principal.accountId, companyId, caseId, request.expectedRevision),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/rejection")
    fun reject(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: RejectCompanyMergeRequest,
    ) = ok(
        reviewUseCase
            .reject(
                RejectCompanyMergeCommand(principal.accountId, companyId, caseId, request.expectedRevision, request.reason),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/appeal", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun appeal(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: SubmitCompanyMergeContactRequest,
    ) = ok(
        contactUseCase
            .appeal(
                SubmitCompanyMergeContactCommand(
                    principal.accountId,
                    companyId,
                    caseId,
                    request.expectedRevision,
                    request.idempotencyKey,
                    request.message,
                ),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/inquiries", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun inquire(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: SubmitCompanyMergeContactRequest,
    ) = ok(
        contactUseCase
            .inquire(
                SubmitCompanyMergeContactCommand(
                    principal.accountId,
                    companyId,
                    caseId,
                    request.expectedRevision,
                    request.idempotencyKey,
                    request.message,
                ),
            ).toResponse(),
    )

    @PostMapping("/api/v1/companies/{companyId}/merge-cases/{caseId}/finalization")
    fun finalize(
        @AuthenticationPrincipal principal: AccountPrincipal,
        @PathVariable @Positive companyId: Long,
        @PathVariable @Positive caseId: Long,
        @Valid @RequestBody request: CompanyMergeRevisionRequest,
    ) = ok(
        reviewUseCase
            .finalize(
                FinalizeCompanyMergeCommand(principal.accountId, companyId, caseId, request.expectedRevision),
            ).toResponse(),
    )

    private fun DecideCompanyMergeMembersRequest.toSelector(): CompanyMergeMemberSelector =
        when {
            sourcePositionId != null && sourceMembershipIds.isEmpty() -> CompanyMergeMemberSelector.SourcePosition(sourcePositionId)
            sourcePositionId == null && sourceMembershipIds.isNotEmpty() -> CompanyMergeMemberSelector.Memberships(sourceMembershipIds)
            else -> throw MateException(GlobalErrorCode.INVALID_INPUT_VALUE)
        }

    private fun CompanyMergeMemberDraftRequest.toCommand(): CompanyMergeMemberDraftCommand =
        CompanyMergeMemberDraftCommand(
            representative,
            targetPositionId,
            targetPositionName,
            permissionPreset,
            extraPermissionCodes,
        )

    private fun <T> ok(body: T): ResponseEntity<CommonResponse<T>> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(CommonResponse.success(body))
}
