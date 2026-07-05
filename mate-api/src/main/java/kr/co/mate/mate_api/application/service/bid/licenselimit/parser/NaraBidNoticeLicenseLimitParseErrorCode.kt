package kr.co.mate.mate_api.application.service.bid.licenselimit.parser

/**
 * 나라장터 면허제한 payload를 파싱할 때 발생할 수 있는 데이터 품질 오류 코드다.
 */
enum class NaraBidNoticeLicenseLimitParseErrorCode {
    INVALID_ENVELOPE,
    NARA_RESULT_ERROR,
    ITEM_NOT_OBJECT,
    MISSING_BID_NOTICE_NO,
    MISSING_BID_NOTICE_ORDER,
    INVALID_GROUP_NO,
    INVALID_SEQUENCE_NO,
}
