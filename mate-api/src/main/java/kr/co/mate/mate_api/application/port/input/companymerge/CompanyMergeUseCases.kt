package kr.co.mate.mate_api.application.port.input.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeCaseType
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeManualSettingsDecision
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeMemberDecisionStatus
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposal
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeProposalResponse
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeRejectionOrigin
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeReviewOpening
import kr.co.mate.mate_api.domain.companymerge.CompanyMergeSendRound
import java.time.OffsetDateTime

/** source 구성원이 회사 합치기 검토를 요청한다. */
fun interface RequestCompanyMergeUseCase {
    /**
     * source의 실제 신청을 저장해 검토를 연다. 같은 신청의 재처리는 기존 저장 결과를 반환한다.
     * @param command source 신청 권한 보유자와 case revision, 신청 메시지
     * @return 실제 신청 후 source에게 허용된 case 상세
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·revision·현재 상태가 유효하지 않으면 실패한다.
     */
    fun request(command: RequestCompanyMergeCommand): CompanyMergeCaseResult
}

/** source 구성원과 verified reviewer가 자신의 범위에 맞는 case 상세를 조회한다. */
fun interface GetCompanyMergeCaseUseCase {
    /**
     * source 자신의 절차 또는 target의 현재 개시 범위에 맞는 상세를 조회한다.
     * @param query 조회 계정과 회사, 사건 ID
     * @return 제안·응답·개시 요약과 허용된 상세. target의 검토 개시 전 구성원은 빈 목록이고 자료 상세는 null이다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력이 잘못되거나 접근 가능한 사건이 없으면 실패한다.
     */
    fun get(query: GetCompanyMergeCaseQuery): CompanyMergeCaseResult
}

/** 회사 화면이 접근 가능한 현재 보호·검토 case를 찾는다. */
fun interface FindCurrentCompanyMergeCaseUseCase {
    /**
     * 현재 접근 가능한 보호·검토 사건을 찾는다.
     * @param query 조회 계정과 회사 ID
     * @return 허용된 사건 결과, 현재 사건이 없으면 null. target 개시 전 상세는 제외한다.
     * @throws kr.co.mate.mate_api.global.exception.MateException 입력이 유효하지 않으면 실패한다.
     */
    fun find(query: FindCurrentCompanyMergeCaseQuery): CompanyMergeCaseResult?
}

/** verified 회사 reviewer가 구성원 초안·설정·대표자 승인·종료 결정을 처리한다. */
interface ReviewCompanyMergeUseCase {
    fun decideMember(command: DecideCompanyMergeMemberCommand): CompanyMergeCaseResult

    fun decideMembers(command: DecideCompanyMergeMembersCommand): CompanyMergeCaseResult

    fun decideManualSettings(command: DecideCompanyMergeManualSettingsCommand): CompanyMergeCaseResult

    fun approveRepresentatives(command: ApproveCompanyMergeRepresentativesCommand): CompanyMergeCaseResult

    /**
     * 개시된 CROSS 검토를 거절하고 새 이의제기 기한을 시작한다. 과거 제안 응답과 연락 이력은 보존한다.
     * @param command 인증 회사 검토자와 case revision, 거절 사유
     * @return 거절 후 case 상세. 같은 거절의 재처리는 기존 결과
     * @throws kr.co.mate.mate_api.global.exception.MateException 권한·revision·현재 상태가 유효하지 않으면 실패한다.
     */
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

/** 조회 권한이 적용된 사건 결과다. reviewRequested는 실제 source 신청이며 별도 수락·자동 개시는 reviewOpening으로 구분한다. */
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
    val proposal: CompanyMergeProposal? = null,
    val proposalResponse: CompanyMergeProposalResponse? = null,
    val reviewOpening: CompanyMergeReviewOpening? = null,
    val rejectionOrigin: CompanyMergeRejectionOrigin? = null,
    val requestRound: CompanyMergeSendRound? = null,
    val proposalRound: CompanyMergeSendRound? = null,
    /**
     * 인증 회사 검토자가 통합 요청 전체를 거절하며 남긴 사유다. 요청을 보낸 원본 회사 사용자가 조회하고
     * rejectionOrigin이 TARGET_REVIEW_REJECTED일 때만 값을 담는다.
     * null은 검토자 거절이 아니거나, 조회자가 검토자 쪽이거나, 사유가 저장되지 않은 예전 거절 건임을 뜻한다.
     * 원본 회사가 제안을 거절하며 남긴 사유(proposalResponse.reason)와는 다른 값이다.
     */
    val rejectionReason: String? = null,
)

/** 현재 조회 시점의 행동 가능성이다. null은 해당 역할의 행동이 아니며 true가 저장 시점의 권한을 보장하지 않는다. */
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
    val canPropose: Boolean? = null,
    val canRespondToProposal: Boolean? = null,
    val canWithdrawRequest: Boolean? = null,
    val canResendRequest: Boolean? = null,
    val canWithdrawProposal: Boolean? = null,
    val canResendProposal: Boolean? = null,
)

enum class CompanyMergeRepresentativeApprovalState {
    NOT_REQUIRED,
    REQUIRED,
    APPROVED,
}

/**
 * 통합 검토 중 인증 회사에서 해당 사건을 검토할 수 있을 때만 구성원 식별용 이메일을 제공한다.
 * 개별 결정은 수정할 수 있으므로 통합 검토가 끝날 때까지 승인·거절한 구성원도 같은 기준을 적용한다.
 */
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
    /** 목록에 표시할 연락 이메일이다. 검토 권한이 없으면 null이다. */
    val email: String?,
    /** 상세에서 확인할 Google 또는 네이버 로그인 이메일이다. 저장된 이메일이나 검토 권한이 없으면 null이다. */
    val googleVerifiedEmail: String?,
)

data class CompanyMergeManualSettingsResult(
    val userConfirmedIndustryCount: Int,
    val manualCapabilityCount: Int,
    val manualCertificationCount: Int,
    val hasBidNoticePreference: Boolean,
)
