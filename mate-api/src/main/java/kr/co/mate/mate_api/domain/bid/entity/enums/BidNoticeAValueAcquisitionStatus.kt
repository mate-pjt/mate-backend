package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 공고별 A 적용 여부와 공식 구성항목 획득 상태다.
 */
enum class BidNoticeAValueAcquisitionStatus {
    WAITING_BASE_AMOUNT,
    APPLICABILITY_UNKNOWN,
    NOT_APPLICABLE,
    PUBLISHED,
    RECONCILIATION_REQUIRED,
    RECHECK_EXHAUSTED,
}
