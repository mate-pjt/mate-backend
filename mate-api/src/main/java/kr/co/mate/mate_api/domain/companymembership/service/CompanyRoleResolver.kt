package kr.co.mate.mate_api.domain.companymembership.service

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyRole
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet

/** 저장된 실제 권한 집합에서 기존 응답에 표시할 ADMIN·AGENT·VIEWER 등급을 계산한다. */
class CompanyRoleResolver {
    /** 전체 leaf, AGENT 최소 권한, VIEWER 순서로 가장 높은 표시 등급을 결정한다. */
    fun resolve(permissions: CompanyPermissionSet): CompanyRole =
        when {
            permissions.containsAll(CompanyPermissionPresetRegistry.adminPermissions) -> CompanyRole.ADMIN
            permissions.containsAll(CompanyPermissionPresetRegistry.agentPermissions) -> CompanyRole.AGENT
            else -> CompanyRole.VIEWER
        }
}
