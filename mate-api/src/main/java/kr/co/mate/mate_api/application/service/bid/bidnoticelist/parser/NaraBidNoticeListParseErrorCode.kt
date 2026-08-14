package kr.co.mate.mate_api.application.service.bid.bidnoticelist.parser

/**
 * 나라장터 source payload 정규화 전 검사에서 사용하는 오류 코드다.
 *
 * batch 오류는 page 전체를 실패시킬 수 있고, item 오류는 해당 item만 제외하고 나머지 item 처리를 계속한다.
 */
enum class NaraBidNoticeListParseErrorCode {
    INVALID_ENVELOPE,
    NARA_RESULT_ERROR,
    ITEM_NOT_OBJECT,
    MISSING_BID_NOTICE_NO,
    MISSING_BID_NOTICE_ORDER,
    BUSINESS_TYPE_MISMATCH,
    INVALID_NOTICE_KIND,
    INVALID_CHANGE_REASON,
    INVALID_SOURCE_VERSION,
    INVALID_DATE_TIME,
    INVALID_NUMBER,
    INVALID_NOTICE_CONTACT,
    INVALID_NOTICE_URL,
    INVALID_NOTICE_NAME,
    INVALID_NOTICE_PUBLISHED_AT,
    INVALID_QUALIFICATION_DEADLINE,
    INVALID_CONTRACT_METHOD,
    INVALID_SUCCESSFUL_BID_METHOD,
    INVALID_LOWER_BOUND_RATE,
    INVALID_ATTACHMENT_PAIR,
    INVALID_ATTACHMENT_URL,
}
