package kr.co.mate.mate_api.domain.companymembership.service

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyMembershipChangeDecision
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet

/** 권한 부여 가능 여부와 대상 등급에 따른 적용 방식을 저장이나 승인 lifecycle 없이 분류한다. */
class CompanyMembershipChangePolicy(
    private val roleResolver: CompanyRoleResolver = CompanyRoleResolver(),
) {
    /** 새 구성원에게 actor가 실제로 보유한 leaf보다 넓은 권한이나 상위 ADMIN을 부여하지 못하게 한다. */
    fun classifyNewMembershipGrant(
        actorPermissions: CompanyPermissionSet,
        requestedPermissions: CompanyPermissionSet,
    ): CompanyMembershipChangeDecision {
        if (!requestedPermissions.isSubsetOf(actorPermissions)) return CompanyMembershipChangeDecision.FORBIDDEN
        if (roleResolver.resolve(requestedPermissions) == CompanyRole.ADMIN && !isAdmin(actorPermissions)) {
            return CompanyMembershipChangeDecision.FORBIDDEN
        }
        return CompanyMembershipChangeDecision.DIRECT
    }

    fun classifyPermissionChange(
        actorPermissions: CompanyPermissionSet,
        targetPermissions: CompanyPermissionSet,
        targetPositionType: CompanyPositionType,
        requestedPermissions: CompanyPermissionSet,
    ): CompanyMembershipChangeDecision {
        if (targetPositionType == CompanyPositionType.REPRESENTATIVE) {
            return classifyRepresentativeTarget(actorPermissions)
        }
        if (!requestedPermissions.isSubsetOf(actorPermissions)) {
            return CompanyMembershipChangeDecision.FORBIDDEN
        }

        val actorRole = roleResolver.resolve(actorPermissions)
        val targetRole = roleResolver.resolve(targetPermissions)
        val requestedRole = roleResolver.resolve(requestedPermissions)
        if (requestedRole == CompanyRole.ADMIN && actorRole != CompanyRole.ADMIN) {
            return CompanyMembershipChangeDecision.FORBIDDEN
        }
        if (requestedRole == CompanyRole.ADMIN && targetRole != CompanyRole.ADMIN) {
            return CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED
        }
        return compare(actorRole, targetRole)
    }

    fun classifyPositionChange(
        actorPermissions: CompanyPermissionSet,
        targetPermissions: CompanyPermissionSet,
        targetPositionType: CompanyPositionType,
    ): CompanyMembershipChangeDecision {
        if (targetPositionType == CompanyPositionType.REPRESENTATIVE) {
            return classifyRepresentativeTarget(actorPermissions)
        }
        return compare(roleResolver.resolve(actorPermissions), roleResolver.resolve(targetPermissions))
    }

    /** Self-demotion은 현재 권한을 제거하는 방향만 허용하고 어떤 새 leaf도 추가할 수 없다. */
    fun classifySelfDemotion(
        currentPermissions: CompanyPermissionSet,
        requestedPermissions: CompanyPermissionSet,
    ): CompanyMembershipChangeDecision =
        if (requestedPermissions.isSubsetOf(currentPermissions)) {
            CompanyMembershipChangeDecision.DIRECT
        } else {
            CompanyMembershipChangeDecision.FORBIDDEN
        }

    fun isAdmin(permissions: CompanyPermissionSet): Boolean = permissions.containsAll(CompanyPermissionPresetRegistry.adminPermissions)

    private fun classifyRepresentativeTarget(actorPermissions: CompanyPermissionSet): CompanyMembershipChangeDecision =
        if (roleResolver.resolve(actorPermissions) == CompanyRole.ADMIN) {
            CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED
        } else {
            CompanyMembershipChangeDecision.FORBIDDEN
        }

    private fun compare(
        actorRole: CompanyRole,
        targetRole: CompanyRole,
    ): CompanyMembershipChangeDecision =
        when {
            actorRole.rank < targetRole.rank -> CompanyMembershipChangeDecision.FORBIDDEN
            actorRole.rank == targetRole.rank -> CompanyMembershipChangeDecision.TARGET_APPROVAL_REQUIRED
            else -> CompanyMembershipChangeDecision.DIRECT
        }

    private val CompanyRole.rank: Int
        get() =
            when (this) {
                CompanyRole.ADMIN -> 3
                CompanyRole.AGENT -> 2
                CompanyRole.VIEWER -> 1
            }
}
