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

/** 다른 회사와 합칠 때는 원본 회사가 기한 안에 검토를 신청한 뒤에만 검토 행동을 연다. */
class CompanyMergeReviewAvailabilityPolicy {
    fun canRequest(
        caseType: CompanyMergeCaseType,
        status: CompanyMergeCaseStatus,
        reviewRequested: Boolean,
        decisionDueAt: OffsetDateTime?,
        now: OffsetDateTime,
    ): Boolean =
        caseType == CompanyMergeCaseType.CROSS_COMPANY &&
            status == CompanyMergeCaseStatus.REVIEW_PENDING &&
            !reviewRequested &&
            decisionDueAt != null &&
            now.isBefore(decisionDueAt)

    fun canReview(
        caseType: CompanyMergeCaseType,
        reviewRequested: Boolean,
    ): Boolean = caseType == CompanyMergeCaseType.IN_PLACE_MEMBER_REVIEW || reviewRequested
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
    fun requireFinalizable(
        reviewRequested: Boolean,
        memberDecisions: Collection<CompanyMergeMemberDecisionStatus>,
        manualSettingsDecision: CompanyMergeManualSettingsDecision,
        existingRepresentativeCount: Int,
        selectedRepresentativeMembershipIds: Set<Long>,
        representativeApprovalValid: Boolean,
    ) {
        require(reviewRequested) { "Merge review request is required" }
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
