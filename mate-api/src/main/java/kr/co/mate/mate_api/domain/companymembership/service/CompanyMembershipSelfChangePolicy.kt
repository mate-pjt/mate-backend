package kr.co.mate.mate_api.domain.companymembership.service

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPositionType
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionPresetRegistry
import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet

/** 본인의 권한·직급 변경 자격을 판단한다. 화면 진입 안내와 실제 대표자 취임 조건을 제공한다. */
class CompanyMembershipSelfChangePolicy {
    private val changes = CompanyMembershipChangePolicy()

    /**
     * 본인이 권한 축소나 대표자 해제를 선택할 수 있으면 편집 진입을 안내한다.
     * 최소 VIEWER는 제거할 권한이 없고, 마지막 일반 ADMIN은 축소하면 관리자가 사라져 진입을 열지 않는다.
     * 대표자는 ADMIN을 유지한 채 일반 직급으로 내려올 수 있으므로 마지막 ADMIN이어도 진입할 수 있다.
     * 실제 요청의 부분집합·일반 직급·최신 관리자 수 검증은 변경 흐름에서 수행한다.
     * @param permissions 현재 활성 본인 소속의 실제 전체 권한. 최소 VIEWER를 포함하는 유효 집합
     * @param positionType 현재 본인 직급의 종류. 대표자는 권한 유지 직급 해제를 선택할 수 있다
     * @param activeAdminCount 조회 시점 같은 회사의 활성 ADMIN 수
     * @return 편집 가능한 선택지가 있으면 true. false는 현재 조건에서 유효한 선택지가 없음을 뜻하며 true도 저장 성공을 보장하지 않는다
     */
    fun canStartSelfDemotion(
        permissions: CompanyPermissionSet,
        positionType: CompanyPositionType,
        activeAdminCount: Int,
    ): Boolean {
        if (changes.isAdmin(permissions)) {
            return activeAdminCount > 1 || positionType == CompanyPositionType.REPRESENTATIVE
        }
        return permissions.toSet() != CompanyPermissionPresetRegistry.viewerPermissions
    }

    /**
     * 대표자가 없는 회사의 ADMIN만 본인 의사로 대표자가 된다. 다른 대표자가 있으면 이 직접 취임 경로를 열지 않는다.
     * 이미 본인이 같은 대표자인 동일 상태 요청은 취임이 아니므로 호출자가 별도로 처리한다.
     * @param permissions 현재 활성 본인 소속의 실제 전체 권한
     * @param activeRepresentativeCount 같은 회사의 현재 활성 대표자 수. 변경 시 회사 잠금 안에서 조회한 수를 사용한다
     * @return ADMIN이고 대표자가 0명이면 true. false이면 새로운 본인 취임을 직접 실행할 수 없다
     */
    fun canAppointRepresentative(
        permissions: CompanyPermissionSet,
        activeRepresentativeCount: Int,
    ): Boolean = changes.isAdmin(permissions) && activeRepresentativeCount == 0
}
