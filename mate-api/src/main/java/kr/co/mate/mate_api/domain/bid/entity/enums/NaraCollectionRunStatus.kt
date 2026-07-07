package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 나라장터 수집 실행 묶음 전체의 진행 상태다.
 */
enum class NaraCollectionRunStatus {
    /** 수집 실행이 진행 중이다. */
    RUNNING,

    /** 수집 실행에 필요한 작업이 모두 정상 완료됐다. */
    COMPLETED,

    /** 일부 작업은 성공했고 일부 작업은 실패했다. */
    PARTIALLY_FAILED,

    /** 수집 실행 전체가 실패했다. */
    FAILED,
}
