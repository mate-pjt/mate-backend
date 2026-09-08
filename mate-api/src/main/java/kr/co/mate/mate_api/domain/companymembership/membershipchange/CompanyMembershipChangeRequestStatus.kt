package kr.co.mate.mate_api.domain.companymembership.membershipchange

/** 기존 구성원 변경 요청의 영속 처리 상태. 시간 경과만으로 종료하지 않는다. */
enum class CompanyMembershipChangeRequestStatus {
    PENDING,
    APPLIED,
    REJECTED,
    CANCELED,
    INVALIDATED,
}
