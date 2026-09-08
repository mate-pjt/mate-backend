package kr.co.mate.mate_api.domain.companymembership.membershipchange

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.service.CompanyMembershipChangePolicy
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet
import kr.co.mate.mate_api.global.exception.CompanyMembershipErrorCode
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException

/** 기존 등급·부분집합 규칙을 변경 종류별로 합친다. 한 항목이라도 금지되면 동의 요청으로 우회할 수 없다. */
class CompanyMembershipChangeRequestPolicy {
    private val changes = CompanyMembershipChangePolicy()

    /**
     * @param kind 사용자가 명시적으로 요청한 변경 범위
     * @return 실제 변경이나 no-op 여부와 무관하게 필요한 행동 leaf 집합
     */
    fun requiredPermissions(kind: CompanyMembershipChangeKind): Set<CompanyPermission> =
        when (kind) {
            CompanyMembershipChangeKind.POSITION -> setOf(CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT)
            CompanyMembershipChangeKind.PERMISSIONS -> setOf(CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE)
            CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS ->
                setOf(
                    CompanyPermission.COMPANY_MEMBER_PROFILE_EDIT,
                    CompanyPermission.COMPANY_MEMBER_PERMISSION_MANAGE,
                )
            CompanyMembershipChangeKind.REMOVE -> setOf(CompanyPermission.COMPANY_MEMBER_REMOVE)
        }

    /**
     * @param actorPermissions 현재 실행자가 보유한 leaf. 과거 발행자 snapshot을 대신 넣지 않는다
     * @param proposal 전체 전후 상태. 현재 유효한 새 제안만 분류한다
     * @return 기존 직접 적용, 대상 동의 필요 또는 금지. 회사·본인·version 검사는 호출자의 책임
     */
    fun classify(
        actorPermissions: CompanyPermissionSet,
        proposal: CompanyMembershipChangeProposal,
    ): CompanyMembershipChangeDecision {
        if (!actorPermissions.containsAll(requiredPermissions(proposal.kind))) return CompanyMembershipChangeDecision.FORBIDDEN
        val before = proposal.beforePermissions.toCurrentPermissions()
        val requested = proposal.proposedPermissions?.toCurrentPermissions()
        val decisions = mutableListOf<CompanyMembershipChangeDecision>()
        if (proposal.kind != CompanyMembershipChangeKind.PERMISSIONS) {
            decisions +=
                if (proposal.proposedPosition?.type == CompanyPositionType.REPRESENTATIVE) {
                    if (changes.isAdmin(
                            actorPermissions,
                        )
                    ) {
                        CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED
                    } else {
                        CompanyMembershipChangeDecision.FORBIDDEN
                    }
                } else {
                    changes.classifyPositionChange(actorPermissions, before, proposal.beforePosition.type)
                }
        }
        if (proposal.kind == CompanyMembershipChangeKind.PERMISSIONS ||
            proposal.kind == CompanyMembershipChangeKind.POSITION_AND_PERMISSIONS
        ) {
            decisions += changes.classifyPermissionChange(actorPermissions, before, proposal.beforePosition.type, requireNotNull(requested))
        }
        return when {
            CompanyMembershipChangeDecision.FORBIDDEN in decisions -> CompanyMembershipChangeDecision.FORBIDDEN
            CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED in decisions ->
                CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED
            else -> CompanyMembershipChangeDecision.DIRECT
        }
    }

    /**
     * @param kind 사용자가 명시한 변경 범위
     * @param current 현재 대상 권한
     * @param nextPositionType 제안 직급 유형. REMOVE에서는 null
     * @param submitted 권한 변경 종류에만 전달하는 현재 규칙으로 검증한 최종 집합
     * @return REMOVE는 null, 대표자 POSITION 지정은 전체 ADMIN, 나머지는 명시 집합 또는 유지할 현재 권한
     * @throws MateException 대표자를 유지하는 권한 변경이나 대표자 결합 지정의 권한이 모순인 경우
     */
    fun proposedPermissions(
        kind: CompanyMembershipChangeKind,
        current: CompanyPermissionSet,
        nextPositionType: CompanyPositionType?,
        submitted: CompanyPermissionSet?,
    ): CompanyPermissionSet? {
        val proposed =
            when (kind) {
                CompanyMembershipChangeKind.REMOVE -> null
                CompanyMembershipChangeKind.POSITION ->
                    if (nextPositionType == CompanyPositionType.REPRESENTATIVE) {
                        CompanyPermissionSet.of(CompanyPermissionPresetRegistry.adminPermissions)
                    } else {
                        current
                    }
                else -> requireNotNull(submitted)
            }
        if (nextPositionType == CompanyPositionType.REPRESENTATIVE &&
            proposed?.containsAll(CompanyPermissionPresetRegistry.adminPermissions) != true
        ) {
            throw MateException(
                if (kind ==
                    CompanyMembershipChangeKind.PERMISSIONS
                ) {
                    CompanyMembershipErrorCode.REPRESENTATIVE_PERMISSION_CONFLICT
                } else {
                    GlobalErrorCode.INVALID_INPUT_VALUE
                },
            )
        }
        return proposed
    }

    /**
     * @param proposal 대상이 동의할 전체 전후 상태
     * @return 현재 전체 ADMIN을 가진 대상이 제안 반영으로 ADMIN을 잃거나 소속 종료되면 true
     */
    fun reducesAdmin(proposal: CompanyMembershipChangeProposal): Boolean {
        val admin = CompanyPermissionPresetRegistry.adminPermissions.map { it.name }.toSet()
        return proposal.beforePermissions.toCodes().containsAll(admin) &&
            proposal.proposedPermissions?.toCodes()?.containsAll(admin) != true
    }

    /**
     * @param proposal 적용할 고정 제안
     * @param activeAdminCount 이미 소속 반영된 활성 ADMIN 수. mutation에서는 회사 lock 안에서 읽어야 한다
     * @return 적용하면 마지막 ADMIN을 없애므로 현재 차단해야 할 때 true. 대표자 직급만 해제하고 ADMIN 유지하면 false
     */
    fun removesLastAdmin(
        proposal: CompanyMembershipChangeProposal,
        activeAdminCount: Int,
    ): Boolean = reducesAdmin(proposal) && activeAdminCount <= 1

    /**
     * @param proposal 검증한 전체 전후 제안
     * @return REMOVE가 아니며 직급 정의·권한 집합이 모두 동일해 쓰기가 필요 없으면 true
     */
    fun isUnchanged(proposal: CompanyMembershipChangeProposal): Boolean =
        proposal.kind != CompanyMembershipChangeKind.REMOVE &&
            proposal.beforePosition == proposal.proposedPosition &&
            proposal.beforePermissions == proposal.proposedPermissions
}
