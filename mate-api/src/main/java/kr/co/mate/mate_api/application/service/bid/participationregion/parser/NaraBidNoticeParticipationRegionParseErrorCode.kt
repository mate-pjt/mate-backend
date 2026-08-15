package kr.co.mate.mate_api.application.service.bid.participationregion.parser

/**
 * 나라장터 참가가능지역 원문 JSON parser가 기록하는 오류 코드다.
 */
enum class NaraBidNoticeParticipationRegionParseErrorCode {
    /** 응답 envelope 구조가 기대와 다르다. */
    INVALID_ENVELOPE,

    /** 나라장터 응답 resultCode가 정상 코드가 아니다. */
    NARA_RESULT_ERROR,

    /** item이 JSON 객체가 아니다. */
    ITEM_NOT_OBJECT,

    /** 공고번호가 없다. */
    MISSING_BID_NOTICE_NO,

    /** 공고차수가 없다. */
    MISSING_BID_NOTICE_ORDER,

    /** 참가가능지역명이 없다. */
    MISSING_REGION_NAME,

    /** 제한순번이 숫자가 아니거나 0 이하 값이다. */
    INVALID_LIMIT_SEQUENCE_NO,

    /** 등록일시가 존재하지만 나라장터 시각 형식으로 해석할 수 없다. */
    INVALID_REGISTRATION_DATE,
}
