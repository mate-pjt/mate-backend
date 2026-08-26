package kr.co.mate.mate_api.domain.companymerge

import kr.co.mate.mate_api.domain.companymembership.enums.CompanyPermission

/** 충돌 처리 중인 회사에서 현재 사용자가 가질 수 있는 변경 범위다. */
enum class CompanyMergeAccessState {
    NORMAL,
    INITIATOR,
    READ_ONLY_MEMBER,
}

/** 기존 구성원은 조회·합치기·이의제기만 허용하고 새 인증자만 회사 관리를 계속하게 한다. */
class CompanyMergeAccessPolicy {
    /** 권한 자체와 별도로 충돌 수명주기가 해당 기능을 허용하는지 판단한다. */
    fun allows(
        state: CompanyMergeAccessState,
        permission: CompanyPermission,
    ): Boolean =
        when (state) {
            CompanyMergeAccessState.NORMAL,
            CompanyMergeAccessState.INITIATOR,
            -> true
            CompanyMergeAccessState.READ_ONLY_MEMBER -> permission in READ_ONLY_PERMISSIONS
        }

    private companion object {
        val READ_ONLY_PERMISSIONS =
            setOf(
                CompanyPermission.COMPANY_INFORMATION_VIEW,
                CompanyPermission.COMPANY_MEMBER_LIST_VIEW,
                CompanyPermission.COMPANY_MERGE_REQUEST,
                CompanyPermission.COMPANY_APPEAL_SUBMIT,
            )
    }
}
