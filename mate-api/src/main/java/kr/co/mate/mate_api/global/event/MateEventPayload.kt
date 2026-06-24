package kr.co.mate.mate_api.global.event

/**
 * Mate 내부 이벤트가 전달하는 payload의 공통 계약이다.
 *
 * 이벤트 종류를 payload가 직접 소유하게 해서 서로 다른 eventType과 payload가 잘못 조합되는 것을 막는다.
 */
interface MateEventPayload {
    val eventType: MateEventType
}
