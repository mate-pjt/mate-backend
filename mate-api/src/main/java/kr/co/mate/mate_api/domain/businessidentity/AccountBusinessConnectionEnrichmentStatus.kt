package kr.co.mate.mate_api.domain.businessidentity

/** 번호만 연결한 사업자의 나라장터 업종 보강이 어디까지 진행됐는지 화면에 알려 주는 상태다. */
enum class AccountBusinessConnectionEnrichmentStatus {
    PENDING,
    PROCESSING,
    RETRY_WAIT,
    SUCCEEDED,
    FAILED,
    CANCELLED,
}
