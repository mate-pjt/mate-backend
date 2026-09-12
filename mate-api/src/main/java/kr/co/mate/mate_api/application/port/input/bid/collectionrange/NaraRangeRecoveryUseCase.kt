package kr.co.mate.mate_api.application.port.input.bid.collectionrange

/** 한 번의 서버 복구 결과이며 외부 제출 확인을 원천 성공으로 세지 않는다. */
data class NaraRangeRecoveryResult(
    val inspected: Int,
    val closed: Int,
    val httpCalls: Int,
)

/** 영속 후보를 주기적으로 조정한다. 비활성 상태는 아무 것도 조회·실행하지 않는다. */
interface NaraRangeRecoveryUseCase {
    /**
     * 만료 정리를 우선하고 제한된 대상의 준비/제출을 진행한다. 호출 도중 업무 오류는 안전하게 기록하고 다른 후보로 진행한다.
     * @return 검사/운영 종료/실제 HTTP 호출 횟수다. 원천 수집 성공 개수가 아니다.
     */
    fun recover(): NaraRangeRecoveryResult
}
