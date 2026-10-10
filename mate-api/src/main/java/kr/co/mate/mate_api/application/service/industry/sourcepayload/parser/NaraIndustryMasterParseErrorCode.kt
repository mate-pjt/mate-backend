package kr.co.mate.mate_api.application.service.industry.sourcepayload.parser

/**
 * 나라장터 업종 마스터 원문을 정규화하기 전에 발견할 수 있는 parser 오류 코드다.
 */
enum class NaraIndustryMasterParseErrorCode {
    INVALID_ENVELOPE,
    NARA_RESULT_ERROR,
    ITEM_NOT_OBJECT,
    MISSING_INDUSTRY_CODE,
    MISSING_INDUSTRY_NAME,
    INVALID_INCLUDED_LICENSE_RELATION,
    MISSING_RELATION_NAME,
    INVALID_FIELD,
    DUPLICATE_INDUSTRY_CODE,
}
