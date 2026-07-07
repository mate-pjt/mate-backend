package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 나라장터 수집 실행이 어떤 목적의 수집인지 나타낸다.
 */
enum class NaraCollectionMode {
    /** 평소 운영 배치처럼 최근 시간 범위를 주기적으로 수집한다. */
    INCREMENTAL,

    /** 과거 데이터를 특정 기간으로 다시 채운다. */
    BACKFILL,

    /** 운영자가 문제를 고치기 위해 특정 범위를 수동으로 다시 수집한다. */
    MANUAL_REPAIR,
}
