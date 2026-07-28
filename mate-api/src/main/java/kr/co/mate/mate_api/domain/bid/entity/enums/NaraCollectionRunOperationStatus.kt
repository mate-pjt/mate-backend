package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 수집 실행 안의 개별 작업 진행 상태다.
 */
enum class NaraCollectionRunOperationStatus {
    /** 아직 시작하지 않은 상태다. */
    PENDING,

    /** 작업을 진행 중인 상태다. */
    RUNNING,

    /** 작업이 정상 완료된 상태다. */
    COMPLETED,

    /** 일부 원문 JSON 또는 일부 row 처리에 실패한 상태다. */
    PARTIALLY_FAILED,

    /** 작업 자체가 실패한 상태다. */
    FAILED,

    /** 선행 작업 실패로 시작하지 못한 상태다. */
    SKIPPED,

    /** 작업은 시작됐지만 선행 작업 실패로 실행 진행이 중단된 상태다. */
    ABORTED,
}
