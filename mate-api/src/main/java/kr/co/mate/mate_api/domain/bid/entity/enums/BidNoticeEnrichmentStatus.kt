package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 공고별 보강 데이터 수집 상태다.
 */
enum class BidNoticeEnrichmentStatus {
    /** 아직 상태를 확정하지 않았다. */
    UNKNOWN,

    /** 해당 보강 데이터 row가 하나 이상 확인됐다. */
    HAS_ROWS,

    /** 이번 수집 범위 응답에서는 해당 보강 데이터 row가 없었다. */
    NO_ROWS,

    /** 보강 데이터 조회나 처리에 실패했다. */
    FETCH_FAILED,
}
