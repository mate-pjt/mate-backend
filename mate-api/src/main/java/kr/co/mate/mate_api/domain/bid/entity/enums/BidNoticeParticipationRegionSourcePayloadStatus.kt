package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 참가가능지역 원문 JSON 저장 데이터의 처리 상태다.
 */
enum class BidNoticeParticipationRegionSourcePayloadStatus {
    /** 원문 JSON은 저장됐지만 아직 정규화 결과가 확정되지 않은 상태다. */
    RECEIVED,

    /** 모든 item이 공고별 참가가능지역 row로 정규화된 상태다. */
    PROCESSED,

    /** 일부 item은 저장됐고 일부 item은 실패 기록으로 남은 상태다. */
    PARTIALLY_PROCESSED,

    /** 정상 반영된 item이 없거나 원문 envelope 오류처럼 전체 처리가 실패한 상태다. */
    FAILED,
}
