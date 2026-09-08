package kr.co.mate.mate_api.domain.companymembership.service

import kr.co.mate.mate_api.domain.companymembership.vo.CompanyPermissionSet

/** 본인이 대표자로 취임할 수 있는 권한과 회사 상태를 판단한다. 실제 변경과 화면 안내가 같은 조건을 사용한다. */
class CompanyMembershipSelfChangePolicy {
    private val changes = CompanyMembershipChangePolicy()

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
