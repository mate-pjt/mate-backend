package kr.co.mate.mate_api.application.port.input.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import java.time.OffsetDateTime

/** source 구성원이 회사 합치기 검토를 요청한다. */
fun interface RequestCompanyMergeUseCase {
    fun request(command: RequestCompanyMergeCommand): CompanyMergeCaseResult
}

/** source 구성원과 verified reviewer가 자신의 범위에 맞는 case 상세를 조회한다. */
fun interface GetCompanyMergeCaseUseCase {
    fun get(query: GetCompanyMergeCaseQuery): CompanyMergeCaseResult
}

/** 회사 화면이 접근 가능한 현재 보호·검토 case를 찾는다. */
fun interface FindCurrentCompanyMergeCaseUseCase {
    fun find(query: FindCurrentCompanyMergeCaseQuery): CompanyMergeCaseResult?
}

/** verified 회사 reviewer가 구성원 초안·설정·대표자 승인·종료 결정을 처리한다. */
interface ReviewCompanyMergeUseCase {
    fun decideMember(command: DecideCompanyMergeMemberCommand): CompanyMergeCaseResult

    fun decideMembers(command: DecideCompanyMergeMembersCommand): CompanyMergeCaseResult

    fun decideManualSettings(command: DecideCompanyMergeManualSettingsCommand): CompanyMergeCaseResult

    fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesCommand): CompanyMergeCaseResult

    fun reject(command: RejectCompanyMergeCommand): CompanyMergeCaseResult

    /**
     * 검토 결정을 소속에 반영하고 합치기를 완료한다. 완료된 요청은 권한 확인 뒤 기존 완료 결과를 반환한다.
     *
     * @param command 인증 회사의 검토자, 대상 case와 화면에서 확인한 revision
     * @return 반영 후 case 상세. 완료 재요청이면 이미 저장된 완료 상세
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·revision·검토 조건이 맞지 않는 경우.
     * 반영 결과 인증 회사의 실제 활성 관리자가 0명이면 CM006으로 소속·권한·직급·case·부수 변경 전체를 되돌린다.
     */
    fun finalize(command: FinalizeCompanyMergeCommand): CompanyMergeCaseResult
}

data class RequestCompanyMergeCommand(
    val actorAccountId: Long,
    val sourceCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val message: String?,
)

data class GetCompanyMergeCaseQuery(
    val actorAccountId: Long,
    val companyId: Long,
    val caseId: Long,
)

data class FindCurrentCompanyMergeCaseQuery(
    val actorAccountId: Long,
    val companyId: Long,
)

enum class CompanyMergeMemberReviewDecision {
    APPROVE,
    REJECT,
}

data class CompanyMergeMemberDraftCommand(
    val representative: Boolean?,
    val targetPositionId: Long?,
    val targetPositionName: String?,
    val permissionPreset: CompanyPermissionPreset?,
    val extraPermissionCodes: List<String>,
)

data class DecideCompanyMergeMemberCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val sourceMembershipId: Long,
    val expectedRevision: Long,
    val decision: CompanyMergeMemberReviewDecision,
    val draft: CompanyMergeMemberDraftCommand?,
)

sealed interface CompanyMergeMemberSelector {
    data class SourcePosition(
        val sourcePositionId: Long,
    ) : CompanyMergeMemberSelector

    data class Memberships(
        val sourceMembershipIds: Set<Long>,
    ) : CompanyMergeMemberSelector
}

data class DecideCompanyMergeMembersCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val selector: CompanyMergeMemberSelector,
    val decision: CompanyMergeMemberReviewDecision,
    val draft: CompanyMergeMemberDraftCommand?,
)

data class DecideCompanyMergeManualSettingsCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val decision: CompanyMergeManualSettingsDecision,
)

data class ApproveCompanyMergeRepresentativesCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
)

data class RejectCompanyMergeCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val reason: String,
)

data class FinalizeCompanyMergeCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
)

data class CompanyMergeCaseResult(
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
    val actions: CompanyMergeActionAvailabilityResult,
    val members: List<CompanyMergeMemberDecisionResult>,
    val manualSettings: CompanyMergeManualSettingsResult?,
)

data class CompanyMergeActionAvailabilityResult(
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

enum class CompanyMergeRepresentativeApprovalState {
    NOT_REQUIRED,
    REQUIRED,
    APPROVED,
}

data class CompanyMergeMemberDecisionResult(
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

data class CompanyMergeManualSettingsResult(
    val userConfirmedIndustryCount: Int,
    val manualCapabilityCount: Int,
    val manualCertificationCount: Int,
    val hasBidNoticePreference: Boolean,
)
