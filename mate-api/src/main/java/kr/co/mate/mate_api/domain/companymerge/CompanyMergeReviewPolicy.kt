package kr.co.mate.mate_api.domain.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipChangePolicy
import kr.co.mate.mate_api.domain.companymembership.service.CompanyRoleResolver
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import java.time.OffsetDateTime

/** 기존 구성원 한 명에게 저장하는 검토 상태다. */
enum class CompanyMergeMemberDecisionStatus {
    PENDING,
    APPROVED,
    REJECTED,
}

/** 구성원을 승인할 때 적용할 대표자·직급·권한 초안이다. */
data class CompanyMergeMemberDraft(
    val representative: Boolean?,
    val targetPositionId: Long?,
    val targetPositionName: String?,
    val permissionPreset: CompanyPermissionPreset?,
    val extraPermissions: Set<CompanyPermission>,
)

/** 구성원 선택 결과와 추가로 필요한 검토자 권한을 함께 반환한다. */
data class CompanyMergeMemberApprovalPlan(
    val draft: CompanyMergeMemberDraft,
    val permissions: CompanyPermissionSet,
    val requiredReviewerPermissions: Set<CompanyPermission>,
)

class InvalidCompanyMergeMemberDraftException : IllegalArgumentException()

class CompanyMergeReviewerPermissionException : IllegalArgumentException()

/** CROSS 검토는 실제 신청·제안 수락·무응답 만료·운영 판정으로 열린 뒤에만 가능하다. */
class CompanyMergeReviewAvailabilityPolicy {
    /**
     * source가 기한 내 실제 검토 신청을 새로 남길 수 있는지 판단한다.
     * @param caseType 서로 다른 회사인지 구분하는 종류
     * @param status 현재 case 상태
     * @param reviewOpened 실제 개시 또는 구버전 신청 기록으로 검토가 이미 열렸는지 여부
     * @param decisionDueAt 적용 중인 source 신청 보호 기한 또는 제안 응답 기한
     * @param now 주입 Clock의 현재 시각이며 마감 정각은 신청할 수 없다.
     * @return 아직 검토가 열리지 않은 CROSS case에서 기한 내 신청할 수 있으면 true
     */
    fun canRequest(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewOpened: Boolean,
        decisionDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean =
        caseType == CompanyMergeCaseType.CROSS_COMPANY &&
            status == CompanyMergeCaseStatus.REVIEW_PENDING &&
            !reviewOpened &&
            decisionDueAt != null &&
            now.isBefore(decisionDueAt)

    /**
     * 실제 개시 사건이 있는지 확인하며 사람의 신청과 시스템 개시를 같은 기록으로 만들지 않는다.
     * @param caseType 기존 IN_PLACE의 즉시 검토 호환 여부를 구분하는 종류
     * @param reviewOpened 실제 신청·수락·timeout·운영 판정으로 검토가 열렸는지 여부
     * @return 개별 결정과 최종화의 검토 개시 조건이 충족되면 true
     */
    fun canReview(
        caseType: CompanyMergeCaseType,
        reviewOpened: Boolean,
    ): Boolean = caseType == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW || reviewOpened
}

/** 빠른 기본 승인과 명시적인 대표자·직급·권한 변경 규칙을 판단한다. */
class CompanyMergeMemberDecisionPolicy {
    private val roleResolver = CompanyRoleResolver()
    private val membershipChangePolicy = CompanyMembershipChangePolicy(roleResolver)

    /** 일반 구성원은 source 직급명과 VIEWER를 기본으로 하고 source 대표자는 선택 전 상태로 둔다. */
    fun defaultDraft(
        sourcePositionType: CompanyPositionType,
        sourcePositionName: String,
    ): CompanyMergeMemberDraft =
        if (sourcePositionType == CompanyPositionType.REPRESENTATIVE) {
            CompanyMergeMemberDraft(null, null, null, null, emptySet())
        } else {
            CompanyMergeMemberDraft(
                representative = false,
                targetPositionId = null,
                targetPositionName = sourcePositionName,
                permissionPreset = CompanyPermissionPreset.VIEWER,
                extraPermissions = emptySet(),
            )
        }

    /** 승인 초안의 모양과 권한 집합을 검증하고 기본안에서 달라진 부분의 추가 leaf만 계산한다. */
    fun planApproval(
        sourcePositionType: CompanyPositionType,
        sourcePositionName: String,
        draft: CompanyMergeMemberDraft,
        reviewerPermissions: CompanyPermissionSet,
        resolvedTargetPositionName: String?,
    ): CompanyMergeMemberApprovalPlan {
        val representative = draft.representative ?: throw InvalidCompanyMergeMemberDraftException()
        val permissions = resolvePermissions(draft, representative)
        val required = mutableSetOf<CompanyPermission>()
        if (representative) {
            if (roleResolver.resolve(reviewerPermissions) != CompanyRole.ADMIN) {
                throw CompanyMergeReviewerPermissionException()
            }
        } else {
            val targetName = resolvedTargetPositionName ?: throw InvalidCompanyMergeMemberDraftException()
            if (sourcePositionType == CompanyPositionType.REPRESENTATIVE || targetName != sourcePositionName) {
                required += CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT
            }
            if (permissions != CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.VIEWER)) {
                required += CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE
            }
            if (
                membershipChangePolicy.classifyNewMembershipGrant(reviewerPermissions, permissions) !=
                CompanyMembershipChangeDecision.DIRECT
            ) {
                throw CompanyMergeReviewerPermissionException()
            }
        }
        if (!reviewerPermissions.containsAll(required)) throw CompanyMergeReviewerPermissionException()
        return CompanyMergeMemberApprovalPlan(draft, permissions, required)
    }

    private fun resolvePermissions(
        draft: CompanyMergeMemberDraft,
        representative: Boolean,
    ): CompanyPermissionSet {
        if (representative) {
            if (draft.targetPositionId != null || draft.targetPositionName != null) throw InvalidCompanyMergeMemberDraftException()
            if (draft.permissionPreset != CompanyPermissionPreset.ADMIN || draft.extraPermissions.isNotEmpty()) {
                throw InvalidCompanyMergeMemberDraftException()
            }
            return CompanyPermissionPresetRegistry.permissionsFor(CompanyPermissionPreset.ADMIN)
        }
        if ((draft.targetPositionId == null) == (draft.targetPositionName == null)) {
            throw InvalidCompanyMergeMemberDraftException()
        }
        val preset = draft.permissionPreset ?: throw InvalidCompanyMergeMemberDraftException()
        val base = CompanyPermissionPresetRegistry.permissionsFor(preset)
        if (draft.extraPermissions.any { it in base }) throw InvalidCompanyMergeMemberDraftException()
        return CompanyPermissionSet.of(base.toSet() + draft.extraPermissions)
    }
}

/** 모든 검토 결정과 대표자 승인 여부로 최종 병합 가능 여부를 판단한다. */
class CompanyMergeFinalizePolicy {
    /**
     * 검토 개시와 모든 결정·대표자 동의가 준비되어야 최종 이전을 허용한다.
     * @param reviewOpened 사람이 신청했는지와 별개인 실제 검토 개시 여부
     * @param memberDecisions source snapshot의 모든 구성원 결정
     * @param manualSettingsDecision 허용된 수동 자료 이전 결정
     * @param existingRepresentativeCount 인증 회사의 현재 활성 대표자 수
     * @param selectedRepresentativeMembershipIds 대표자로 이전하려는 source 소속 ID 집합
     * @param representativeApprovalValid 해당 후보와 revision에 대한 기존 대표자 승인이 유효한지 여부
     * @throws IllegalArgumentException 검토 미개시, 미결정 구성원·자료 또는 필요한 대표자 동의가 없으면 실패한다.
     */
    fun requireFinalizable(
        reviewOpened: Boolean,
        memberDecisions: Collection<CompanyMergeMemberDecisionStatus>,
        manualSettingsDecision: CompanyMergeManualSettingsDecision,
        existingRepresentativeCount: Int,
        selectedRepresentativeMembershipIds: Set<Long>,
        representativeApprovalValid: Boolean,
    ) {
        require(reviewOpened) { "Merge review opening is required" }
        require(memberDecisions.none { it == CompanyMergeMemberDecisionStatus.PENDING }) {
            "Every source member decision is required"
        }
        require(manualSettingsDecision != CompanyMergeManualSettingsDecision.PENDING) {
            "Manual settings decision is required"
        }
        if (existingRepresentativeCount > 0 && selectedRepresentativeMembershipIds.isNotEmpty()) {
            require(representativeApprovalValid) { "Existing representative approval is required" }
        }
    }
}
