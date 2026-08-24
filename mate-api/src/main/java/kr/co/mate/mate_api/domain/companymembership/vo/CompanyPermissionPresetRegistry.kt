package kr.co.mate.mate_api.domain.companymembership.vo

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission
import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermissionPreset

/** 표시 등급별 시작 권한을 관리하되 ADMIN은 현재 등록된 모든 leaf에서 계산한다. */
object CompanyPermissionPresetRegistry {
    val viewerPermissions: Set<CompanyPermission> =
        setOf(
            CompanyPermission.COMPANY_INFORMATION_VIEW,
            CompanyPermission.COMPANY_MEMBER_LIST_VIEW,
        )

    val agentPermissions: Set<CompanyPermission> =
        viewerPermissions +
            setOf(
                CompanyPermission.COMPANY_INFORMATION_EDIT,
                CompanyPermission.COMPANY_INFORMATION_REFRESH_REQUEST,
                CompanyPermission.COMPANY_INFORMATION_CHANGE_REVIEW,
            )

    val adminPermissions: Set<CompanyPermission>
        get() = CompanyPermission.entries.toSet()

    /** 선택한 preset으로 시작할 유효한 전체 권한 집합을 반환한다. */
    fun permissionsFor(preset: CompanyPermissionPreset): CompanyPermissionSet =
        CompanyPermissionSet.of(
            when (preset) {
                CompanyPermissionPreset.VIEWER -> viewerPermissions
                CompanyPermissionPreset.AGENT -> agentPermissions
                CompanyPermissionPreset.ADMIN -> adminPermissions
            },
        )
}
