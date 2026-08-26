package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDraft
import java.time.OffsetDateTime

/** actor가 source인지 reviewer인지 구분한 조회 모델만 반환한다. */
interface CompanyMergeQueryPort {
    fun findCase(
        actorAccountId: Long,
        companyId: Long,
        caseId: Long,
    ): CompanyMergeCaseView?

    fun findCurrentCase(
        actorAccountId: Long,
        companyId: Long,
    ): CompanyMergeCaseView?
}

/** source에게는 본인 결정만, reviewer에게는 전체 검토 상세만 담는다. */
sealed interface CompanyMergeCaseView {
    val case: CompanyMergeCaseReadModel

    data class Source(
        override val case: CompanyMergeCaseReadModel,
        val ownMember: CompanyMergeMemberDecisionReadModel?,
    ) : CompanyMergeCaseView

    data class Reviewer(
        override val case: CompanyMergeCaseReadModel,
        val members: List<CompanyMergeMemberDecisionReadModel>,
        val manualSettings: CompanyMergeManualSettingsReadModel,
        val facts: CompanyMergeReviewerFactsReadModel,
    ) : CompanyMergeCaseView
}

data class CompanyMergeCaseReadModel(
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
)

data class CompanyMergeReviewerFactsReadModel(
    val actorRepresentative: Boolean,
    val actorCaseReviewer: Boolean,
    val actorPermissions: Set<CompanyPermission>,
    val existingRepresentativeCount: Int,
    val selectedRepresentativeMembershipIds: Set<Long>,
    val representativeApprovalValid: Boolean,
)

data class CompanyMergeMemberDecisionReadModel(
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

data class CompanyMergeManualSettingsReadModel(
    val userConfirmedIndustryCount: Int,
    val manualCapabilityCount: Int,
    val manualCertificationCount: Int,
    val hasBidNoticePreference: Boolean,
)

/** 합치기 요청·검토·최종화를 각 transaction에서 원자 처리한다. */
interface CompanyMergeCommandPersistencePort {
    fun request(command: RequestCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome

    fun decideMembers(command: DecideCompanyMergeMembersPersistenceCommand): CompanyMergePersistenceOutcome

    fun decideManualSettings(command: DecideCompanyMergeManualSettingsPersistenceCommand): CompanyMergePersistenceOutcome

    fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesPersistenceCommand): CompanyMergePersistenceOutcome

    fun reject(command: RejectCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome

    fun finalize(command: FinalizeCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome
}

data class RequestCompanyMergePersistenceCommand(
    val actorAccountId: Long,
    val sourceCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val message: String?,
    val now: OffsetDateTime,
)

data class DecideCompanyMergeMembersPersistenceCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val selection: CompanyMergeMemberSelection,
    val decision: CompanyMergeMemberDecisionAction,
    val draft: CompanyMergeMemberDraft?,
    val now: OffsetDateTime,
)

sealed interface CompanyMergeMemberSelection {
    data class SourcePosition(
        val sourcePositionId: Long,
    ) : CompanyMergeMemberSelection

    data class Memberships(
        val sourceMembershipIds: Set<Long>,
    ) : CompanyMergeMemberSelection
}

enum class CompanyMergeMemberDecisionAction {
    APPROVE,
    REJECT,
}

data class DecideCompanyMergeManualSettingsPersistenceCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val decision: CompanyMergeManualSettingsDecision,
    val now: OffsetDateTime,
)

data class ApproveCompanyMergeRepresentativesPersistenceCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val now: OffsetDateTime,
)

data class RejectCompanyMergePersistenceCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val reason: String,
    val now: OffsetDateTime,
    val appealDueAt: OffsetDateTime,
)

data class FinalizeCompanyMergePersistenceCommand(
    val actorAccountId: Long,
    val verifiedCompanyId: Long,
    val caseId: Long,
    val expectedRevision: Long,
    val now: OffsetDateTime,
)

sealed interface CompanyMergePersistenceOutcome {
    data class Success(
        val caseId: Long,
        val revision: Long,
    ) : CompanyMergePersistenceOutcome

    data object NotFound : CompanyMergePersistenceOutcome

    data object Forbidden : CompanyMergePersistenceOutcome

    data object RevisionConflict : CompanyMergePersistenceOutcome

    data object StateConflict : CompanyMergePersistenceOutcome

    data object InvalidDecision : CompanyMergePersistenceOutcome

    data object RepresentativeApprovalRequired : CompanyMergePersistenceOutcome
}
