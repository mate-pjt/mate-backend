package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 면허제한 source payload의 처리 상태다.
 */
enum class BidNoticeLicenseLimitSourcePayloadStatus {
    /** 원문 snapshot은 저장됐지만 아직 정규화 결과가 확정되지 않은 상태다. */
    RECEIVED,

    /** 모든 item이 정규화 저장까지 완료된 상태다. */
    PROCESSED,

    /** 일부 item은 저장됐고 일부 item은 실패 기록으로 남은 상태다. */
    PARTIALLY_PROCESSED,

    /** 원문 envelope 오류처럼 item 단위로 나눌 수 없어 전체 처리가 실패한 상태다. */
    FAILED,
}
