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
import java.time.OffsetDateTime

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
)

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
)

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
)

data class CompanyMergeManualSettingsResponse(
    val userConfirmedIndustryCount: Int,
    val manualCapabilityCount: Int,
    val manualCertificationCount: Int,
    val hasBidNoticePreference: Boolean,
)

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
    )

private fun CompanyMergeManualSettingsResult.toResponse(): CompanyMergeManualSettingsResponse =
    CompanyMergeManualSettingsResponse(
        userConfirmedIndustryCount,
        manualCapabilityCount,
        manualCertificationCount,
        hasBidNoticePreference,
    )
