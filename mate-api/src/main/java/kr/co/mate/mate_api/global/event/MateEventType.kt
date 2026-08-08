package kr.co.mate.mate_api.global.event

/**
 * Mate 애플리케이션 내부에서 발행하는 이벤트 종류다.
 *
 * 외부 메시지 브로커 계약이 아니라 Spring ApplicationEvent 안에서 이벤트 의미를 식별하는 값이다.
 */
enum class MateEventType {
    SOURCE_PAYLOAD_RECEIVED,
    PARTICIPATION_REGION_SOURCE_PAYLOAD_RECEIVED,
    LICENSE_LIMIT_SOURCE_PAYLOAD_RECEIVED,
    BASE_AMOUNT_SOURCE_PAYLOAD_RECEIVED,
    PURCHASE_ITEM_SOURCE_PAYLOAD_RECEIVED,
    BASE_AMOUNT_MANUAL_COLLECTION_REQUESTED,
    PURCHASE_ITEM_MANUAL_COLLECTION_REQUESTED,
}
