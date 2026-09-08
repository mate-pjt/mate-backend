package kr.co.mate.mate_api.domain.companymembership.membershipchange

/** 기존 구성원 변경 요청의 대상 전제가 달라져 적용할 수 없는 원인. 발행자 사후 권한 상실은 포함하지 않는다. */
enum class CompanyMembershipChangeInvalidationReason {
    TARGET_CHANGED,
    TARGET_ENDED,
    TARGET_UNAVAILABLE,
    PROPOSED_POSITION_UNAVAILABLE,
    PROPOSED_POSITION_CHANGED,
    PROPOSED_PERMISSIONS_INVALID,
}
