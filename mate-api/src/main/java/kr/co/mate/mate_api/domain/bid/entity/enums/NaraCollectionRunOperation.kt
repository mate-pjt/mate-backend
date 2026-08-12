package kr.co.mate.mate_api.domain.bid.entity.enums

/**
 * 하나의 나라장터 수집 실행 안에서 수행되는 개별 작업이다.
 */
enum class NaraCollectionRunOperation {
    /** 나라장터 공고 목록을 시간 범위로 수집한다. */
    BID_NOTICE_LIST,

    /** 나라장터 면허제한 정보를 시간 범위로 수집한다. */
    LICENSE_LIMIT,

    /** 참가 가능 지역 정보를 수집한다. */
    PARTICIPATION_REGION,

    /** 기초금액 정보를 수집한다. */
    BASE_AMOUNT,

    /** 물품·용역 공고의 구매대상 품목을 수집한다. */
    PURCHASE_ITEM,

    /** 개찰·낙찰 결과와 참여업체·복수예비가격을 수집한다. */
    BID_RESULT,
}
