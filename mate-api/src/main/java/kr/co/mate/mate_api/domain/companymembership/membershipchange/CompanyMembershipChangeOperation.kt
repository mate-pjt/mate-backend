package kr.co.mate.mate_api.domain.companymembership.membershipchange

/** 기존 구성원 변경 요청의 동일 명령 재처리를 구별하는 실행 종류다. */
enum class CompanyMembershipChangeOperation {
    CREATE,
    ACCEPT,
    REJECT,
    CANCEL,
}
