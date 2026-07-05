package kr.co.mate.mate_api.application.port.input.bid.licenselimit

/**
 * 면허제한 수집 대상 공고를 고르는 방식이다.
 */
enum class CollectionTargetMode {
    /** 운영 배치가 최근/마감 전 공고를 보강할 때 사용하는 기본 모드다. */
    RECENT,

    /** 과거 공고를 기간 단위로 다시 훑을 때 사용하는 모드다. */
    BACKFILL,

    /** 실패 또는 부분 실패한 면허제한 수집을 다시 시도할 때 사용하는 모드다. */
    RETRY_FAILED,
}
