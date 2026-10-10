package kr.co.mate.mate_api.domain.nara.entity.enums

/**
 * 공통 처리 coordinator가 나라장터 원문 JSON에 맞는 handler를 선택할 때 사용하는 종류다.
 *
 * 나라장터 API의 operation 문자열과 달리 backend 내부 처리 책임을 구분한다.
 */
enum class NaraSourcePayloadType {
    PARTICIPATION_REGION,
    BID_NOTICE_LIST,
    LICENSE_LIMIT,
    BASE_AMOUNT,
    PURCHASE_ITEM,
    BID_RESULT,
    INDUSTRY_MASTER,
}
