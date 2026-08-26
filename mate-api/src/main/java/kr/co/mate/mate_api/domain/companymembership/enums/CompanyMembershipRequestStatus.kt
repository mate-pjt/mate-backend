package kr.co.mate.mate_api.domain.companymembership.enums

/** 소속 신청이 대기에서 취소·승인·거절 중 하나로 끝나는 상태다. */
enum class CompanyMembershipRequestStatus {
    PENDING,
    CANCELED,
    APPROVED,
    REJECTED,
}
