package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 면허제한 원문 JSON이 어떤 범위의 나라장터 응답인지 구분한다.
 */
enum class BidNoticeLicenseLimitRequestScope {
    /** 특정 공고 1건 기준으로 조회한 면허제한 응답이다. */
    BID_NOTICE,

    /** 시간 범위 기준으로 조회한 면허제한 응답이다. */
    WINDOW,
}
