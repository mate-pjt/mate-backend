package kr.co.mate.mate_api.adapter.input.web.companymerge.response

import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeActionAvailabilityResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeCaseResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeManualSettingsResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeMemberDecisionResult
import kr.co.mate.mate_api.application.port.input.companymerge.CompanyMergeRepresentativeApprovalState
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponseDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpenOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendRound
import java.time.OffsetDateTime

/** 실제 신청 여부와 별도 제안·응답·개시를 구분하는 HTTP 응답이다. 개시 전 target의 구성원은 빈 목록, 자료는 null이다. */
data class CompanyMergeCaseResponse(
    val caseId: Long,
    val type: CompanyMergeCaseType,
    val status: CompanyMergeCaseStatus,
    val verifiedCompanyId: Long,
    val verifiedCompanyName: String,
    val sourceCompanyId: Long,
    val sourceCompanyName: String,
    val revision: Long,
    val reviewRequested: Boolean,
    val requestMessage: String?,
    val manualSettingsDecision: CompanyMergeManualSettingsDecision,
    val decisionDueAt: OffsetDateTime?,
    val rejectedAt: OffsetDateTime?,
    val appealDueAt: OffsetDateTime?,
    val appealSubmittedAt: OffsetDateTime?,
    val finalizedAt: OffsetDateTime?,
    val finalizedMemberCount: Int?,
    val cleanupStartedAt: OffsetDateTime?,
    val cleanupCompletedAt: OffsetDateTime?,
    val actions: CompanyMergeActionAvailabilityResponse,
    val members: List<CompanyMergeMemberDecisionResponse>,
    val manualSettings: CompanyMergeManualSettingsResponse?,
    val proposal: CompanyMergeProposalSummaryResponse? = null,
    val proposalResponse: CompanyMergeProposalDecisionResponse? = null,
    val reviewOpening: CompanyMergeReviewOpeningResponse? = null,
    val rejectionOrigin: CompanyMergeRejectionOrigin? = null,
    val requestRound: CompanyMergeSendRound? = null,
    val proposalRound: CompanyMergeSendRound? = null,
    /** 인증 회사 검토자가 통합 요청 전체를 거절한 사유다. 값이 담기는 조건은 CompanyMergeCaseResult.rejectionReason을 따른다. */
    val rejectionReason: String? = null,
)

/** 현재 actor에게 해당되는 행동만 표시한다. null은 해당 actor 역할의 행동이 아님을 뜻하며 저장 시 권한을 다시 확인한다. */
data class CompanyMergeActionAvailabilityResponse(
    val canRequest: Boolean?,
    val canReview: Boolean?,
    val canEditPosition: Boolean?,
    val canManagePermissions: Boolean?,
    val canAssignRepresentative: Boolean?,
    val canDecideManualSettings: Boolean?,
    val canApproveRepresentatives: Boolean?,
    val canReject: Boolean?,
    val canFinalize: Boolean?,
    val canAppeal: Boolean?,
    val canSubmitInquiry: Boolean?,
    val representativeApprovalState: CompanyMergeRepresentativeApprovalState?,
    val canPropose: Boolean? = null,
    val canRespondToProposal: Boolean? = null,
    val canWithdrawRequest: Boolean? = null,
    val canResendRequest: Boolean? = null,
    val canWithdrawProposal: Boolean? = null,
    val canResendProposal: Boolean? = null,
)

/** 기존 팀원의 검토 결과다. 목록의 연락 이메일과 상세의 로그인 이메일(googleVerifiedEmail, 네이버 포함)을 구분한다. */
data class CompanyMergeMemberDecisionResponse(
    val sourceMembershipId: Long,
    val sourceAccountId: Long,
    val displayName: String,
    val sourcePositionId: Long,
    val sourcePositionType: CompanyPositionType,
    val sourcePositionName: String,
    val sourcePermissions: Set<CompanyPermission>,
    val decision: CompanyMergeMemberDecisionStatus,
    val targetRepresentative: Boolean?,
    val targetPositionId: Long?,
    val targetPositionName: String?,
    val permissionPreset: CompanyPermissionPreset?,
    val extraPermissions: Set<CompanyPermission>,
    val email: String?,
    val googleVerifiedEmail: String?,
)

data class CompanyMergeManualSettingsResponse(
    val userConfirmedIndustryCount: Int,
    val manualCapabilityCount: Int,
    val manualCertificationCount: Int,
    val hasBidNoticePreference: Boolean,
)

/**
 * actor에게 허용된 application 결과만 HTTP case 응답으로 직렬화한다.
 * @receiver 접근 범위가 적용된 합치기 조회 결과
 * @return 실제 신청과 제안·응답·개시를 분리한 공개 DTO
 */
fun CompanyMergeCaseResult.toResponse(): CompanyMergeCaseResponse =
    CompanyMergeCaseResponse(
        caseId = caseId,
        type = type,
        status = status,
        verifiedCompanyId = verifiedCompanyId,
        verifiedCompanyName = verifiedCompanyName,
        sourceCompanyId = sourceCompanyId,
        sourceCompanyName = sourceCompanyName,
        revision = revision,
        reviewRequested = reviewRequested,
        requestMessage = requestMessage,
        manualSettingsDecision = manualSettingsDecision,
        decisionDueAt = decisionDueAt,
        rejectedAt = rejectedAt,
        appealDueAt = appealDueAt,
        appealSubmittedAt = appealSubmittedAt,
        finalizedAt = finalizedAt,
        finalizedMemberCount = finalizedMemberCount,
        cleanupStartedAt = cleanupStartedAt,
        cleanupCompletedAt = cleanupCompletedAt,
        actions = actions.toResponse(),
        members = members.map(CompanyMergeMemberDecisionResult::toResponse),
        manualSettings = manualSettings?.toResponse(),
        proposal = proposal?.let { CompanyMergeProposalSummaryResponse(it.message, it.proposedAt, it.responseDueAt) },
        proposalResponse = proposalResponse?.let { CompanyMergeProposalDecisionResponse(it.decision, it.respondedAt, it.reason) },
        reviewOpening = reviewOpening?.let { CompanyMergeReviewOpeningResponse(it.openedAt, it.origin) },
        rejectionOrigin = rejectionOrigin,
        requestRound = requestRound,
        proposalRound = proposalRound,
        rejectionReason = rejectionReason,
    )

private fun CompanyMergeActionAvailabilityResult.toResponse() =
    CompanyMergeActionAvailabilityResponse(
        canRequest,
        canReview,
        canEditPosition,
        canManagePermissions,
        canAssignRepresentative,
        canDecideManualSettings,
        canApproveRepresentatives,
        canReject,
        canFinalize,
        canAppeal,
        canSubmitInquiry,
        representativeApprovalState,
        canPropose,
        canRespondToProposal,
        canWithdrawRequest,
        canResendRequest,
        canWithdrawProposal,
        canResendProposal,
    )

private fun CompanyMergeMemberDecisionResult.toResponse(): CompanyMergeMemberDecisionResponse =
    CompanyMergeMemberDecisionResponse(
        sourceMembershipId,
        sourceAccountId,
        displayName,
        sourcePositionId,
        sourcePositionType,
        sourcePositionName,
        sourcePermissions,
        decision,
        targetRepresentative,
        targetPositionId,
        targetPositionName,
        permissionPreset,
        extraPermissions,
        email,
        googleVerifiedEmail,
    )

private fun CompanyMergeManualSettingsResult.toResponse(): CompanyMergeManualSettingsResponse =
    CompanyMergeManualSettingsResponse(
        userConfirmedIndustryCount,
        manualCapabilityCount,
        manualCertificationCount,
        hasBidNoticePreference,
    )

/** 상대 회사의 구성원 상세 없이 제공하는 최초 제안과 ISO 응답 기한이다. */
data class CompanyMergeProposalSummaryResponse(
    val message: String?,
    val proposedAt: OffsetDateTime,
    val responseDueAt: OffsetDateTime,
)

/** 실제 source 응답이며 개인정보 식별값 없이 결정·시각·거절 사유를 표시한다. */
data class CompanyMergeProposalDecisionResponse(
    val decision: CompanyMergeProposalResponseDecision,
    val respondedAt: OffsetDateTime,
    val reason: String?,
)

/** 자동 개시를 사람의 동의와 구별하는 검토 개시 응답이다. */
data class CompanyMergeReviewOpeningResponse(
    val openedAt: OffsetDateTime,
    val origin: CompanyMergeReviewOpenOrigin,
)
