package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 일반 공고 원문 JSON 저장 데이터의 처리 상태다.
 *
 * 일부 공고는 저장되고 일부 공고는 실패 기록으로 남은 경우에는 PARTIALLY_PROCESSED를 사용한다.
 */
enum class SourcePayloadStatus {
    /** 원문 JSON은 저장됐지만 아직 정규화 처리 결과가 확정되지 않은 상태다. */
    RECEIVED,

    /** backend가 처리권을 잡고 정규화 중인 상태다. */
    PROCESSING,

    /** 일시적 오류로 다음 재시도 시각까지 대기하는 상태다. */
    RETRY_WAIT,

    /** 원문 JSON 안의 모든 공고가 정상 처리된 상태다. */
    PROCESSED,

    /** 일부 공고는 정상 처리됐고 일부 공고는 실패 기록으로 남은 상태다. */
    PARTIALLY_PROCESSED,

    /** 원문 JSON 전체가 처리 실패로 확정된 상태다. */
    FAILED,
}
