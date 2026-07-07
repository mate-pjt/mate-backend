package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 공고에 추가로 붙이는 보강 데이터 종류다.
 */
enum class BidNoticeEnrichmentType {
    /** 나라장터 면허제한 정보다. */
    LICENSE_LIMIT,

    /** 참가 가능 지역 정보다. */
    PARTICIPATION_REGION,

    /** 기초금액 정보다. */
    BASE_AMOUNT,
}
