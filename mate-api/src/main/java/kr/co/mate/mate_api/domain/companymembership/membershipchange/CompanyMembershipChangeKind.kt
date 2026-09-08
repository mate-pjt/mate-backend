package kr.co.mate.mate_api.domain.companymembership.membershipchange

/** 기존 구성원 변경 요청의 변경 범위다. */
enum class CompanyMembershipChangeKind {
    POSITION,
    PERMISSIONS,
    POSITION_AND_PERMISSIONS,
    REMOVE,
}
