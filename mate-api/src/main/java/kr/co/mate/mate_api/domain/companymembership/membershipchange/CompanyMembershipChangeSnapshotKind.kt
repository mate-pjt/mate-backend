package kr.co.mate.mate_api.domain.companymembership.membershipchange

/** 기존 구성원 변경 요청의 권한 보관 주체와 시점다. */
enum class CompanyMembershipChangeSnapshotKind {
    BEFORE,
    PROPOSED,
    ISSUER,
}
