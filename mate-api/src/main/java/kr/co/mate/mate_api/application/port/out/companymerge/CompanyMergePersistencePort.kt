package kr.co.mate.mate_api.application.port.out.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDraft
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposal
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponse
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpening
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendRound
import java.time.OffsetDateTime

/** actor가 source인지 reviewer인지 구분한 조회 모델만 반환한다. */
interface CompanyMergeQueryPort {
    /**
     * actor 자신의 source 절차 또는 적격 target 검토 범위를 조회한다.
     * @param actorAccountId 요청한 계정 ID
     * @param companyId actor가 조회할 source 또는 인증 회사 ID
     * @param caseId 조회할 case ID
     * @return 접근 가능한 case. target은 개시 전 구성원·자료 상세가 없으며 접근 불가·부재는 null이다.
     */
    fun findCase(
        actorAccountId: Long,
        companyId: Long,
        caseId: Long,
    ): CompanyMergeCaseView?

    /**
     * 회사가 현재 처리할 수 있는 case를 actor 접근 범위로 조회한다.
     * @param actorAccountId 요청한 계정 ID
     * @param companyId 조회하는 source 또는 인증 회사 ID
     * @return 접근 가능한 현재 case이며 target 개시 전 상세는 제외한다. 현재 case가 없거나 접근 불가하면 null이다.
     */
    fun findCurrentCase(
        actorAccountId: Long,
        companyId: Long,
    ): CompanyMergeCaseView?
}

/** source는 자신의 절차를 읽고 reviewer의 구성원·자료 상세는 실제 검토 개시 후에만 담는다. */
sealed interface CompanyMergeCaseView {
    val case: CompanyMergeCaseReadModel

    data class Source(
        override val case: CompanyMergeCaseReadModel,
        val ownMember: CompanyMergeMemberDecisionReadModel?,
        val actorPermissions: Set<CompanyPermission> = ownMember?.sourcePermissions.orEmpty(),
    ) : CompanyMergeCaseView

    data class Reviewer(
        override val case: CompanyMergeCaseReadModel,
        val members: List<CompanyMergeMemberDecisionReadModel>,
        val manualSettings: CompanyMergeManualSettingsReadModel?,
        val facts: CompanyMergeReviewerFactsReadModel,
    ) : CompanyMergeCaseView
}

/** 실제 source 신청과 제안·응답·개시 이력을 분리해 전달하는 사건 저장값이다. */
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
    val proposal: CompanyMergeProposal? = null,
    val proposalResponse: CompanyMergeProposalResponse? = null,
    val reviewOpening: CompanyMergeReviewOpening? = null,
    val rejectionOrigin: CompanyMergeRejectionOrigin? = null,
    val requestRound: CompanyMergeSendRound? = null,
    val proposalRound: CompanyMergeSendRound? = null,
    val reviewProgress: Boolean = false,
    /** 사건에 저장된 거절 사유 원문이다. 누가 거절했는지는 rejectionOrigin으로 구분한다. null은 사유가 저장되지 않은 사건이다. */
    val rejectionReason: String? = null,
)

/** 검토자의 현재 권한과 최종화 가능 여부를 계산할 저장 사실이다. */
data class CompanyMergeReviewerFactsReadModel(
    val actorRepresentative: Boolean,
    val actorCaseReviewer: Boolean,
    val actorPermissions: Set<CompanyPermission>,
    val existingRepresentativeCount: Int,
    /** 인증 회사에서 승인되어 반영된 활성 관리자 수. 진행 중 이어받기 snapshot은 승인 초안도 제외한다. */
    val confirmedActiveAdminCount: Int,
    val selectedRepresentativeMembershipIds: Set<Long>,
    val representativeApprovalValid: Boolean,
)

/** 통합 대상에 포함된 원본 회사 구성원이다. 이메일 두 값은 진행 중인 사건의 검토자 조회에서만 읽는다. */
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
    val email: String? = null,
    val googleVerifiedEmail: String? = null,
)

data class CompanyMergeManualSettingsReadModel(
    val userConfirmedIndustryCount: Int,
    val manualCapabilityCount: Int,
    val manualCertificationCount: Int,
    val hasBidNoticePreference: Boolean,
)

/**
 * 합치기 요청·검토·최종화를 각 transaction에서 원자 처리한다.
 * 요청 Clock은 실제 선행 기록을 하한으로 보정하고 마이크로초로 절삭하여 판정과 저장에 함께 사용한다.
 * 저장된 기한은 유지하고 새 거절의 이의제기 기한은 보정된 거절 시각부터 기존 기간 정책으로 계산한다.
 */
interface CompanyMergeCommandPersistencePort {
    /**
     * 실제 신청과 검토 개시를 같은 transaction에 저장한다. 동일한 실제 신청은 기존 결과를 반환한다.
     * @param command source 권한 보유자와 기대 revision, 메시지 및 서버 신청 시각
     * @return 신청 revision 또는 쓰기 전 접근·상태 충돌
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·revision·현재 상태가 유효하지 않으면 실패한다.
     */
    fun request(command: RequestCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome

    /**
     * 선택한 원본 구성원들의 검토 초안을 함께 저장한다.
     * @param command 실제 검토자와 사건, 기대 revision 및 선택 내용과 요청 시각
     * @return 변경된 revision 또는 쓰기 전 접근·상태·선택 충돌
     */
    fun decideMembers(command: DecideCompanyMergeMembersPersistenceCommand): CompanyMergePersistenceOutcome

    /**
     * 검토자의 수동 회사 자료 이전 선택을 저장한다.
     * @param command 실제 검토자와 사건, 기대 revision 및 선택 내용과 요청 시각
     * @return 변경된 revision 또는 쓰기 전 접근·상태·선택 충돌
     */
    fun decideManualSettings(command: DecideCompanyMergeManualSettingsPersistenceCommand): CompanyMergePersistenceOutcome

    /**
     * 현재 대표자가 선택된 대표자 후보에 동의한 사실을 저장한다.
     * @param command 실제 검토자와 사건, 기대 revision 및 선택 내용과 요청 시각
     * @return 변경된 revision 또는 쓰기 전 접근·상태·선택 충돌
     */
    fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesPersistenceCommand): CompanyMergePersistenceOutcome

    /**
     * 현재 검토 거절과 새 이의제기 기간을 저장하며 과거 제안 응답·연락은 보존한다.
     * @param command 인증 회사 검토자와 기대 revision, 거절 사유와 요청 시각. 이의제기 마감은 보정된 거절 시각에서 기존 기간으로 산출한다
     * @return 거절 revision 또는 같은 거절의 기존 결과, 쓰기 전 접근·상태 충돌
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·revision·현재 상태가 유효하지 않으면 실패한다.
     */
    fun reject(command: RejectCompanyMergePersistenceCommand): CompanyMergePersistenceOutcome

    /**
     * 검토 결과와 완료 상태를 한 transaction으로 반영한다.
     *
     * @param command 인증 회사 검토자, case, 기대 revision과 완료 기준 시각
     * @return 완료 결과 또는 쓰기 전 발견한 접근·상태 충돌. 완료 재요청은 기존 완료 revision
     * @throws kr.co.mate.mate_api.global.exception.MateException 반영 결과 인증 회사의 활성 관리자가 없으면
     * LAST_ADMIN_REQUIRED로 전체 변경을 rollback한다. 쓰기 후 실패는 outcome으로 반환하지 않는다.
     */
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
