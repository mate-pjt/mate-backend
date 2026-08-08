package kr.co.mate.mate_api.domain.nara.entity.enums

/**
 * 나라장터 원문 JSON 처리 작업의 실행 상태다.
 *
 * 원문 보존 상태가 아니라 worker의 작업권, 재시도 대기, 최종 처리 결과를 표현한다.
 */
enum class NaraSourcePayloadJobStatus {
    /** 원문과 처리 작업이 저장됐지만 아직 worker가 처리권을 가져가지 않은 상태다. */
    RECEIVED,

    /** processing token을 가진 worker가 처리 중인 상태다. */
    PROCESSING,

    /** 일시적 오류가 발생해 다음 재시도 시각을 기다리는 상태다. */
    RETRY_WAIT,

    /** 처리 대상 item을 오류 없이 모두 반영한 상태다. */
    PROCESSED,

    /**
     * item-level 오류가 포함된 처리 완료 상태다.
     * 기존 payload type은 성공·실패 item이 모두 있어야 하며 PURCHASE_ITEM은 성공 0건·실패 양수도 허용한다.
     */
    PARTIALLY_PROCESSED,

    /** 원문 envelope나 페이지 자체를 신뢰 가능한 item 결과로 확정하지 못했거나 최대 재시도 횟수를 소진한 상태다. */
    FAILED,
}
