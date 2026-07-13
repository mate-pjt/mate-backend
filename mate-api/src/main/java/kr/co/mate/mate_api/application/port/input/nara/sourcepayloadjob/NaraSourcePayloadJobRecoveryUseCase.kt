package kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob

/**
 * 처리 신호가 유실되거나 처리 중 서버가 종료된 나라장터 원문 처리 Job을 다시 제출하는 기능이다.
 */
fun interface NaraSourcePayloadJobRecoveryUseCase {
    /** 현재 지원 중인 원문 처리 종류의 복구 대상 Job을 실행 대기열에 다시 제출한다. */
    fun recover(): NaraSourcePayloadJobRecoveryResult
}
